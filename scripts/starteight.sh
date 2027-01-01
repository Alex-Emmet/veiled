#!/usr/bin/env bash
set -uo pipefail

veiled_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd -- "$veiled_root"

usage() {
    cat <<'USAGE'
Usage: bash scripts/starteight.sh [-t] [-s] [clients]

Options:
  -t  Skip tests and optional checks.
  -s  Do not start the local server.

Arguments:
  clients  Number of clients to start. Must be at least 1.
           Default: 7.
USAGE
}

skip_checks=0
start_server=1

while getopts ":ts" opt; do
    case "$opt" in
        t)
            skip_checks=1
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
readonly client_root="run/starteight"

if ! mkdir -p -- "$client_root"; then
    exit 1
fi

# Each client Gradle invocation is started with setsid. The PID stored here is
# therefore also the session ID inherited by the Java processes it launches.
declare -A client_by_pid=()

server_pid=""
server_input_pid=""
server_input_fd=""
runtime_dir=""
hyprland_watcher_pid=""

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

        if [[ "$line" == *'Done ('*')! For help, type "help"' ]]; then
            : >"$runtime_dir/server.ready"
        fi
    done
}

# ---------------------------------------------------------------------------
# Hyprland placement
# ---------------------------------------------------------------------------

running_on_hyprland() {
    [[ -n "${HYPRLAND_INSTANCE_SIGNATURE:-}" ]] && \
        command -v hyprctl >/dev/null 2>&1
}

move_hyprland_window_to_workspace_1() {
    local address="$1"
    local selector

    address="${address#0x}"
    selector="address:0x${address}"

    # Hyprland 0.55+ Lua dispatcher syntax.
    if hyprctl dispatch \
        "hl.dsp.window.move({ workspace = \"1\", follow = false, window = \"$selector\" })" \
        >/dev/null 2>&1
    then
        return 0
    fi

    # Hyprland <= 0.54 dispatcher syntax.
    hyprctl dispatch movetoworkspacesilent "1,$selector" >/dev/null 2>&1
}

watch_hyprland_client_windows() {
    local -A pending_sessions=()
    local address=""
    local window_pid=""
    local session_id=""
    local clients_output=""

    # This function runs in a background subshell after all clients have been
    # started, so it gets a complete snapshot of their session IDs.
    for session_id in "${!client_by_pid[@]}"; do
        pending_sessions["$session_id"]=1
    done

    while ((${#pending_sessions[@]} > 0)); do
        if ! clients_output="$(hyprctl clients 2>/dev/null)"; then
            sleep 0.25
            continue
        fi

        # hyprctl's plain clients output contains one "Window <address>" line
        # and one indented "pid:" line per window. No jq dependency is needed.
        while read -r address window_pid; do
            [[ -n "$address" && -n "$window_pid" ]] || continue

            session_id="$(ps -o sid= -p "$window_pid" 2>/dev/null || true)"
            session_id="${session_id//[[:space:]]/}"

            [[ -n "$session_id" ]] || continue
            [[ -n "${pending_sessions[$session_id]+x}" ]] || continue

            if move_hyprland_window_to_workspace_1 "$address"; then
                unset 'pending_sessions[$session_id]'
            fi
        done < <(
            awk '
                /^Window[[:space:]]+/ {
                    address = $2
                    next
                }

                /^[[:space:]]*pid:[[:space:]]*[0-9]+/ {
                    pid = $0
                    sub(/^[[:space:]]*pid:[[:space:]]*/, "", pid)

                    if (address != "") {
                        print address, pid
                    }
                }
            ' <<<"$clients_output"
        )

        # Do not keep the watcher alive for a client that exited before
        # creating a window.
        for session_id in "${!pending_sessions[@]}"; do
            if ! kill -0 "$session_id" 2>/dev/null; then
                unset 'pending_sessions[$session_id]'
            fi
        done

        if ((${#pending_sessions[@]} > 0)); then
            sleep 0.25
        fi
    done
}

# ---------------------------------------------------------------------------
# Cleanup
# ---------------------------------------------------------------------------

cleanup() {
    if [[ -n "$hyprland_watcher_pid" ]]; then
        kill -TERM "$hyprland_watcher_pid" 2>/dev/null || true
        wait "$hyprland_watcher_pid" 2>/dev/null || true
    fi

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

    if [[ -n "$hyprland_watcher_pid" ]]; then
        kill -TERM "$hyprland_watcher_pid" 2>/dev/null || true
        hyprland_watcher_pid=""
    fi

    if [[ -n "$server_input_pid" ]]; then
        kill -TERM "$server_input_pid" 2>/dev/null || true
        server_input_pid=""
    fi

    local pid

    for pid in "${!client_by_pid[@]}"; do
        # Every Gradle invocation runs in its own process group/session.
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

verification_args=()
if (( skip_checks )); then
    # The H2 fixture check is also a dependency of the development launch tasks.
    verification_args=(-x :h2:verifyH2PatchContracts)
    if ! ./gradlew \
        --console=plain \
        :assemble \
        "${verification_args[@]}"
    then
        crashing "Build failed. Nothing started."
        exit 1
    fi

    compile_finished "Compile finished."
    printf 'Tests and optional checks skipped (-t).\n'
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
        "${verification_args[@]}" \
        runServer \
        --args="--port $server_port nogui" \
        <&"$server_input_fd" \
        > >(stream_server_logs) 2>&1 &

    server_pid=$!

    # Forward complete terminal input lines into the Minecraft server while it
    # starts. Input written before the server console is ready remains on the
    # FIFO until Gradle/the server reads it.
    #
    # Examples:
    #   stop
    #   list
    #   op VeiledDev1
    #   say hello
    exec {terminal_input_fd}<&0
    (
        while IFS= read -r line; do
            printf '%s\n' "$line" >&"$server_input_fd" || break
        done
    ) <&"$terminal_input_fd" &
    exec {terminal_input_fd}<&-

    server_input_pid=$!

    ready_deadline=$((SECONDS + 180))
    until [[ -f "$runtime_dir/server.ready" ]]; do
        if (( interrupted )); then
            wait "$server_pid" 2>/dev/null || true
            exit 130
        fi
        if ! kill -0 "$server_pid" 2>/dev/null; then
            crashing "Server exited before it was ready. See $server_log."
            exit 1
        fi
        if (( SECONDS >= ready_deadline )); then
            crashing "Server startup timed out. See $server_log."
            stop_all
            wait "$server_pid" 2>/dev/null || true
            exit 1
        fi
        sleep 0.25
    done
else
    starting "Server disabled (-s)."
fi

# ---------------------------------------------------------------------------
# Clients
# ---------------------------------------------------------------------------

starting "Starting $clients clients..."

for ((i = 1; i <= clients; i++)); do
    if (( interrupted )); then
        break
    fi

    client_args="--username VeiledDev$i"

    if (( start_server )); then
        client_args+=" --quickPlayMultiplayer $server_host:$server_port"
    fi

    client_log="$client_root/client-$i.log"
    setsid ./gradlew \
        --no-daemon \
        --console=plain \
        "-PveiledClientRunDir=$client_root/client-$i" \
        "${verification_args[@]}" \
        runClient \
        --args="$client_args" \
        >"$client_log" 2>&1 &

    pid=$!
    client_by_pid["$pid"]=$i

    starting "Launching client $i. Log: $client_log"
done

if running_on_hyprland; then
    starting "Hyprland detected. Moving client windows to workspace 1."
    watch_hyprland_client_windows &
    hyprland_watcher_pid=$!
fi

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

    # wait -n only waits for jobs that Bash has not already reaped.
    for pid in "${wait_pids[@]}"; do
        if ! kill -0 "$pid" 2>/dev/null; then
            finished_pid="$pid"
            wait "$pid"
            status=$?
            break
        fi
    done
    if [[ -z "$finished_pid" ]]; then
        wait -n -p finished_pid "${wait_pids[@]}"
        status=$?
    fi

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
    client_log="$client_root/client-$client.log"

    if (( stopping )); then
        stopping "Client $client stopped."
    elif grep -Fq 'Failed to create window:' "$client_log"; then
        crashing "Client $client could not create a window. See $client_log."
        exit_code=1
    elif (( status == 0 )); then
        printf 'Client %s shut down correctly.\n' "$client"
    else
        crashing "Client $client crashed with exit code $status. See $client_log."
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
