#!/usr/bin/env bash
set -uo pipefail

usage() {
    cat <<'USAGE'
Usage: ./run-dev.sh [-t] [-s] [clients]

Options:
  -t  Skip tests. Tests do not need to pass because they are not run.
  -s  Do not start the local server.

Arguments:
  clients  Number of clients to start. Must be at least 1.
           Default: 7.

Examples:
  ./run-dev.sh
  ./run-dev.sh 12
  ./run-dev.sh -t 12
  ./run-dev.sh -s 4
  ./run-dev.sh -t -s 20
USAGE
}

skip_tests=0
start_server=1

while getopts ":ts" opt; do
    case "$opt" in
        t)
            skip_tests=1
            ;;
        s)
            start_server=0
            ;;
        *)
            usage >&2
            exit 2
            ;;
    esac
done

shift $((OPTIND - 1))

if (( $# > 1 )); then
    usage >&2
    exit 2
fi

clients="${1:-7}"

if [[ ! "$clients" =~ ^[1-9][0-9]*$ ]]; then
    echo "clients must be a positive integer." >&2
    exit 2
fi

readonly server_host="127.0.0.1"
readonly server_port=25565
readonly server_log="server.log"

declare -A client_by_pid

server_pid=""
server_input_pid=""
server_input_fd=""
runtime_dir=""

stopping=0
interrupted=0
exit_code=0

# ---------------------------------------------------------------------------
# Colors
# ---------------------------------------------------------------------------

if [[ -t 1 ]]; then
    C_RESET=$'\033[0m'
    C_GREEN=$'\033[32m'
    C_BLUE=$'\033[34m'
    C_YELLOW=$'\033[33m'
    C_RED=$'\033[31m'
    C_CYAN=$'\033[36m'
else
    C_RESET=""
    C_GREEN=""
    C_BLUE=""
    C_YELLOW=""
    C_RED=""
    C_CYAN=""
fi

readonly C_RESET
readonly C_GREEN
readonly C_BLUE
readonly C_YELLOW
readonly C_RED
readonly C_CYAN

compile_finished() {
    printf '%b%s%b\n' "$C_GREEN" "$*" "$C_RESET"
}

tests_finished() {
    printf '%b%s%b\n' "$C_GREEN" "$*" "$C_RESET"
}

starting() {
    printf '%b%s%b\n' "$C_BLUE" "$*" "$C_RESET"
}

stopping() {
    printf '%b%s%b\n' "$C_YELLOW" "$*" "$C_RESET"
}

crashing() {
    printf '%b%s%b\n' "$C_RED" "$*" "$C_RESET" >&2
}

server_log_line() {
    printf '%b[SERVER]%b %s\n' \
        "$C_CYAN" \
        "$C_RESET" \
        "$1"
}

# ---------------------------------------------------------------------------
# Server logging
# ---------------------------------------------------------------------------

stream_server_logs() {
    local line

    while IFS= read -r line || [[ -n "$line" ]]; do
        # Keep server.log free of ANSI color sequences.
        printf '%s\n' "$line" >>"$server_log"

        # Display the same output in the terminal with a colored prefix.
        server_log_line "$line"
    done
}

# ---------------------------------------------------------------------------
# Cleanup
# ---------------------------------------------------------------------------

cleanup() {
    if [[ -n "$server_input_pid" ]]; then
        kill -TERM "$server_input_pid" 2>/dev/null || true
        wait "$server_input_pid" 2>/dev/null || true
    fi

    if [[ -n "$server_input_fd" ]]; then
        exec {server_input_fd}>&- 2>/dev/null || true
    fi

    if [[ -n "$runtime_dir" ]]; then
        rm -rf -- "$runtime_dir"
    fi
}

stop_all() {
    if (( stopping )); then
        return
    fi

    stopping=1

    if (( start_server )); then
        stopping "Stopping clients and server..."
    else
        stopping "Stopping clients..."
    fi

    if [[ -n "$server_input_pid" ]]; then
        kill -TERM "$server_input_pid" 2>/dev/null || true
        server_input_pid=""
    fi

    local pid

    for pid in "${!client_by_pid[@]}"; do
        # Every Gradle invocation runs in its own process group.
        kill -TERM -- "-$pid" 2>/dev/null || true
    done

    if [[ -n "$server_pid" ]]; then
        kill -TERM -- "-$server_pid" 2>/dev/null || true
    fi
}

handle_signal() {
    interrupted=1
    stop_all
}

trap handle_signal INT TERM
trap cleanup EXIT

# ---------------------------------------------------------------------------
# Build and tests
# ---------------------------------------------------------------------------

starting "Building Veiled..."

if (( skip_tests )); then
    # Build everything, but exclude both normal JUnit tests and Fabric GameTests.
    if ! ./gradlew \
        --console=plain \
        build \
        -x test \
        -x runGameTest
    then
        crashing "Build failed. Nothing started."
        exit 1
    fi

    compile_finished "Compile finished."
    printf 'Tests skipped (-t).\n'
else
    # One Gradle invocation.
    #
    # `build` already includes the Loom/Fabric GameTest tasks in this project.
    # Adding `test` here includes the normal JVM test suite in the same Gradle
    # task graph. Gradle will execute each task at most once.
    if ! ./gradlew \
        --console=plain \
        build \
        test
    then
        crashing "Build or tests failed. Nothing started."
        exit 1
    fi

    compile_finished "Compile finished."
    tests_finished "Tests finished."
fi

# ---------------------------------------------------------------------------
# Server
# ---------------------------------------------------------------------------

if (( start_server )); then
    runtime_dir="$(mktemp -d -t veiled-run.XXXXXX)"
    server_fifo="$runtime_dir/server.stdin"

    mkfifo "$server_fifo"

    # Opening both sides here prevents either side from blocking while the
    # Gradle process is being created.
    exec {server_input_fd}<>"$server_fifo"

    # Start with a fresh log for this run.
    : >"$server_log"

    starting "Starting server on ${server_host}:${server_port}..."

    printf 'Server log file: %s\n' "$server_log"
    printf 'Terminal input is forwarded to the server console.\n'

    setsid ./gradlew \
        --no-daemon \
        --console=plain \
        runServer \
        --args="--port $server_port nogui" \
        <&"$server_input_fd" \
        > >(stream_server_logs) 2>&1 &

    server_pid=$!

    starting "Waiting for server to accept connections..."

    # Wait until the Minecraft server has bound its port.
    while ! (echo >"/dev/tcp/$server_host/$server_port") 2>/dev/null; do
        if (( interrupted )); then
            wait "$server_pid" 2>/dev/null || true
            server_pid=""
            exit 130
        fi

        if ! kill -0 "$server_pid" 2>/dev/null; then
            wait "$server_pid"
            status=$?

            server_pid=""

            if (( status == 0 )); then
                status=1
            fi

            crashing \
                "Server exited before becoming ready with exit code $status."

            printf '\nLast server log lines:\n'
            tail -n 50 "$server_log" 2>/dev/null || true

            exit "$status"
        fi

        sleep 1
    done

    starting "Server ready."

    # Forward complete terminal input lines into the Minecraft server.
    #
    # Examples:
    #   stop
    #   list
    #   op VeiledDev1
    #   say hello
    (
        while IFS= read -r line; do
            printf '%s\n' "$line" >&"$server_input_fd" || break
        done
    ) &

    server_input_pid=$!
else
    starting "Server disabled (-s)."
fi

# ---------------------------------------------------------------------------
# Clients
# ---------------------------------------------------------------------------

starting "Starting $clients clients..."

for ((i = 1; i <= clients; i++)); do
    client_args="--username VeiledDev$i"

    if (( start_server )); then
        client_args+=" --server $server_host --port $server_port"
    fi

    setsid ./gradlew \
        --no-daemon \
        --console=plain \
        runClient \
        --args="$client_args" \
        >/dev/null 2>&1 &

    pid=$!
    client_by_pid["$pid"]=$i

    starting "Client $i started."
done

# ---------------------------------------------------------------------------
# Process monitoring
# ---------------------------------------------------------------------------

while ((${#client_by_pid[@]} > 0)); do
    finished_pid=""

    if [[ -n "$server_pid" ]]; then
        wait_pids=(
            "$server_pid"
            "${!client_by_pid[@]}"
        )
    else
        wait_pids=(
            "${!client_by_pid[@]}"
        )
    fi

    wait -n -p finished_pid "${wait_pids[@]}"
    status=$?

    # wait may return because SIGINT or SIGTERM interrupted it.
    if [[ -z "${finished_pid-}" ]]; then
        continue
    fi

    # -----------------------------------------------------------------------
    # Server exited
    # -----------------------------------------------------------------------

    if [[ -n "$server_pid" && "$finished_pid" == "$server_pid" ]]; then
        server_pid=""

        if [[ -n "$server_input_pid" ]]; then
            kill -TERM "$server_input_pid" 2>/dev/null || true
            server_input_pid=""
        fi

        if (( stopping )); then
            stopping "Server stopped."
        elif (( status == 0 )); then
            stopping "Server shut down."
            stop_all
        else
            crashing "Server crashed with exit code $status."

            exit_code=1
            stop_all
        fi

        continue
    fi

    # -----------------------------------------------------------------------
    # Client exited
    # -----------------------------------------------------------------------

    client="${client_by_pid[$finished_pid]}"
    unset 'client_by_pid[$finished_pid]'

    if (( stopping )); then
        stopping "Client $client stopped."
    elif (( status == 0 )); then
        printf 'Client %s shut down correctly.\n' "$client"
    else
        crashing "Client $client crashed with exit code $status."
        exit_code=1
    fi
done

# ---------------------------------------------------------------------------
# Last client closed
# ---------------------------------------------------------------------------

if [[ -n "$server_pid" ]]; then
    if (( ! stopping )); then
        stopping=1
        stopping "All clients closed. Stopping server..."
    fi

    if [[ -n "$server_input_pid" ]]; then
        kill -TERM "$server_input_pid" 2>/dev/null || true
        server_input_pid=""
    fi

    kill -TERM -- "-$server_pid" 2>/dev/null || true

    wait "$server_pid" 2>/dev/null || true
    server_pid=""
fi

if (( interrupted )); then
    stopping "All processes stopped."
    exit 130
fi

exit "$exit_code"
