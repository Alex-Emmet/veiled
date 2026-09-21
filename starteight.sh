#!/usr/bin/env bash
set -uo pipefail

clients="${1:-8}"

if ! [[ "$clients" =~ ^[1-9][0-9]*$ ]]; then
    printf 'usage: %s [client-count]\n' "$0" >&2
    exit 2
fi

echo "Building Veiled..."

if ! ./gradlew build; then
    echo "Build failed. No clients started."
    exit 1
fi

echo "Build successful."
echo "Starting $clients clients..."

declare -A client_by_pid
stopping=0

stop_clients() {
    if (( stopping )); then
        return
    fi

    stopping=1

    echo
    echo "Stopping clients..."

    for pid in "${!client_by_pid[@]}"; do
        # Each client is started in its own process group.
        kill -TERM -- "-$pid" 2>/dev/null || true
    done
}

trap stop_clients INT TERM

for ((i = 1; i <= clients; i++)); do
    # --no-daemon keeps the Gradle invocation and the Minecraft process
    # associated with this process tree instead of handing work to a
    # shared Gradle daemon.
    #
    # setsid gives every client its own process group, allowing the trap
    # above to terminate the entire client rather than just ./gradlew.
    setsid ./gradlew \
        --no-daemon \
        --console=plain \
        runClient \
        --args="--username VeiledDev$i" \
        >/dev/null 2>&1 &

    pid=$!
    client_by_pid["$pid"]=$i

    echo "Client $i started."
done

exit_code=0

while ((${#client_by_pid[@]} > 0)); do
    finished_pid=""

    wait -n -p finished_pid "${!client_by_pid[@]}"
    status=$?

    # wait can itself be interrupted by Ctrl+C. In that case the trap has
    # already sent SIGTERM to all clients, so simply continue waiting for
    # their actual termination.
    if [[ -z "$finished_pid" ]]; then
        continue
    fi

    client="${client_by_pid[$finished_pid]}"
    unset 'client_by_pid[$finished_pid]'

    if (( stopping )); then
        echo "Client $client stopped."
    elif (( status == 0 )); then
        echo "Client $client shut down correctly."
    else
        echo "Client $client crashed."
        exit_code=1
    fi
done

if (( stopping )); then
    echo "All clients stopped."
    exit 130
fi

exit "$exit_code"
