# Client diagnostics implementation

The game process owns its exporter through `TelemetryHub`. An integrated server shares that owner and detaches its own diagnostic sources at stop. A dedicated server and the relay each have a process shutdown path. Owner-thread shutdown and the JVM hook share one close attempt. The hook closes thread-safe admission and waits on the existing attempt within its remaining deadline.

Producers submit observations, operations, or incidents. The shared schema allowlists categories and fields. Observations carry numeric window measurements. Operations retain their original monotonic duration and epoch start with native trace identifiers. Incidents remain separate issue events and can link to the operation that owns the failure. Stack normalization removes messages and source paths.

The runtime collector schedules terminal records before errors and routine work. The dedicated terminal slot preserves one final incident admission. The transport serializes and persists envelopes on its owning worker and runs HTTP on a separate sender. A persistence receipt confirms the file and directory barriers. It can return false when the platform cannot provide both barriers, even if a published file exists.

The spool records retry eligibility as a monotonic deadline while the process is alive. A restart subtracts elapsed wall time from the saved remaining delay. If the wall clock moved backward, recovery uses the saved remaining duration. A wall clock correction while the process was stopped cannot establish actual elapsed time. Legacy absolute deadlines stay readable.

An unreadable quota snapshot is moved intact to the owned quarantine when possible. The transport keeps the owner lock, preserves envelope files, and applies the seven-day maximum quota cooldown. An unsupported future state schema stops replay and replacement until a compatible build or operator recovery is available.

A timeout can leave the remote submission outcome unknown. The transport keeps the envelope eligible for a later attempt and protects it until local request cleanup is complete. At-least-once delivery can produce duplicate receiving attempts.
