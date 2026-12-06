package net.methanium.veiled.telemetry;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

final class TelemetrySchema {
    private TelemetrySchema() { }

    private static final String DEVICE = "release build minecraft loader java java_vendor os arch gpu_vendor gpu_name gpu_driver graphics_backend window_width window_height vsync render_distance frame_limit fullscreen frame_budget_source";
    private static final String CLIENT = DEVICE + " operation_id parent_operation_id connection_generation configuration_revision work_origin transparency phase screen sprinting moving focused heap_used_bytes heap_max_bytes gc_collections gc_collection_millis diagnostics_dropped frames_observed eligible_frames_observed workload navigation_reason room_surface startup_stage panorama_state map_operation_stage voice_state launch_mode selection_matches voice_activation_mode";
    private static final String CLIENT_INCIDENT = CLIENT + " component schema diagnostic_session fingerprint signal failure_point stack_truncated detector_kind sustained_evidence";
    private static final String TRANSPORT_CONTEXT = "transport_component direction";
    private static final String TRANSPORT_BYTES = "writes write_sum_nanos written_bytes window_duration_nanos";
    private static final String DURATION = "count sum_nanos maximum_nanos";
    private static final String DURATION_BUCKET = "duration_bucket_([0-9]|[1-5][0-9]|6[0-3])";
    private static final String FRAME = "sequence window_start_unix_ms window_duration_nanos active_frames active_nanos window_max_nanos window_mean_nanos budgeted_frames budgeted_nanos over_budget_frames excess_budget_nanos invalid_intervals configuration_revision";
    private enum Type { OBSERVATION, OPERATION, INCIDENT }
    private record Rule(Type type, java.util.Set<String> context, java.util.Set<String> numbers, String extensions) { }
    private static final Map<String, Rule> RULES = rules();

    private static Map<String, Rule> rules() {
        var rules = new java.util.HashMap<String, Rule>();
        add(rules, Type.OBSERVATION, "process.health", "storage_state runtime_state",
            "heap_used_bytes heap_max_bytes threads uptime_ms processors wall_anchor_ms monotonic_anchor_nanos window_duration_nanos gc_count_total gc_millis_total gc_count_delta gc_millis_delta cpu_time_nanos_delta admitted persisted http_attempted http_accepted pending_items pending_bytes lost storage_failures sdk_discarded schema_rejected", null);
        add(rules, Type.OBSERVATION, "process.profile.summary", "coverage stack_summary_schema",
            "samples gc_count gc_duration_nanos stack_replacements interval_start_ms interval_end_ms", null);
        add(rules, Type.OBSERVATION, "process.profile.unavailable", "reason", "", null);
        add(rules, Type.OBSERVATION, "client.environment", DEVICE, "configuration_revision", null);
        add(rules, Type.OBSERVATION, "client.collection.health", "",
            "frames_observed eligible_frames_observed failed_or_dropped_work incident_occurrences suppressed_captures", null);
        add(rules, Type.OBSERVATION, "client.stage.window", "stage histogram_schema",
            DURATION + " units sequence window_duration_nanos configuration_revision", DURATION_BUCKET);
        add(rules, Type.OBSERVATION, "client.frame.window", "component workload policy_version sustained_state sustained_evidence duration_histogram_schema frame_budget_source",
            FRAME, "coverage_(active_world|active_ui|transition|loading|paused|unfocused|minimized|unknown)_(frames|nanos)|active_duration_bucket_[0-8]");
        add(rules, Type.OBSERVATION, "client.watchdog.recovered", "", "duration_nanos renderer_reload_operation", null);
        add(rules, Type.OBSERVATION, "server.watchdog.settled", "operation_id server_instance_id watchdog_outcome", "operation_ns", null);
        add(rules, Type.OBSERVATION, "server.health", "server_instance_id", "occurrences suppressed suppressed_repeats suppressed_budget admitted rejected watchdog_occurrences watchdog_suppressed", null);
        add(rules, Type.OBSERVATION, "performance.window", "scope domain stage histogram_schema", DURATION + " start_nanos end_nanos sequence", DURATION_BUCKET);
        add(rules, Type.OBSERVATION, "performance.counter.window", "counter", "count sequence window_duration_nanos", null);
        add(rules, Type.OBSERVATION, "performance.gauge", "gauge", "value sampled_unix_ms", null);
        add(rules, Type.OBSERVATION, "hosting.transport.queue", TRANSPORT_CONTEXT,
            TRANSPORT_BYTES + " queued_packets queued_bytes failures queue_age_count queue_age_sum_nanos queue_age_max_nanos",
            "drop_(queue_full|byte_limit|expired|not_ready|closed|too_large|invalid|rate_limited|no_route)");
        add(rules, Type.OBSERVATION, "hosting.transport.pipe", TRANSPORT_CONTEXT,
            TRANSPORT_BYTES + " write_failures blocked_max_nanos", null);
        add(rules, Type.OBSERVATION, "hosting.transport.close", "transport_component reason", "count window_duration_nanos", null);
        add(rules, Type.OBSERVATION, "relay.voice.totals", "",
            "received_bytes_total authenticated_bytes_total forwarded_bytes_total global_limited_total leg_limited_total oversized_total unknown_association_total stale_total invalid_total replay_total missing_endpoint_total remote_unreachable_total association_exhausted_total", null);
        add(rules, Type.OBSERVATION, "server.movement.window", "context_id operation reason night_rejection displacement_histogram_schema",
            "count", "displacement_bucket_[0-5]");
        add(rules, Type.OBSERVATION, "voice.decision.window", "decision scope", "count", null);
        add(rules, Type.OBSERVATION, "voice.interval.window", "interval histogram_schema boundary", DURATION + " window_duration_nanos sequence", DURATION_BUCKET);
        for (String event : fields("deferred presentation retry reference_missing template_invalid tooltip_layout"))
            add(rules, Type.OBSERVATION, "client.recap." + event, "reason", "count", null);
        for (String event : fields("server.started server.stopped"))
            add(rules, Type.OBSERVATION, event, "runtime", "", null);
        add(rules, Type.OBSERVATION, "relay.catalogue.window", "route catalogue_result",
            "count sum_nanos written_bytes window_duration_nanos", null);
        add(rules, Type.OBSERVATION, "relay.started", "", "", null);

        add(rules, Type.OPERATION, "client.operation", CLIENT + " stage requested_surface content_source background_source end_reason",
            "units queue_wait_nanos assembly_nanos execution_nanos input_to_request_nanos input_to_response_nanos input_to_screen_nanos input_to_background_nanos input_to_content_nanos input_to_menu_nanos request_to_response_nanos background_to_content_nanos", null);
        add(rules, Type.OPERATION, "server.startup.operation", "operation_id match_id coverage",
            "operation_ns map_revision participants omitted_spans", "counter_(requiredChunks|completedChunks)");
        add(rules, Type.OPERATION, "server.publication.operation", "operation_id",
            "map_revision capture_ns queue_wait_ns acoustic_execution_ns navigation_execution_ns captured_sections reused_sections navigation_artifact_bytes", null);
        add(rules, Type.OPERATION, "server.photography.operation", "stage operation_id", "queue_wait_nanos execution_nanos hook_failures", null);

        for (String category : fields("client.error client.frame_stall client.anomaly client.manual client.test_upload"))
            add(rules, Type.INCIDENT, category, CLIENT_INCIDENT, "frame_interval_nanos baseline_nanos target_budget_nanos", null);
        add(rules, Type.INCIDENT, "client.watchdog.stalled", "renderer_reload_phase renderer_reload_trigger",
            "heartbeat_age_nanos renderer_reload_operation", null);
        add(rules, Type.INCIDENT, "server.watchdog.stalled", "operation_id server_instance_id stage thread_state", "tick heartbeat_age_ns stage_age_ns", null);
        add(rules, Type.INCIDENT, "server.failure", "stage server_instance_id match_id operation_id mechanical_phase", "tick map_revision public_view_revision", null);
        add(rules, Type.INCIDENT, "server.startup.failure", "stage match_id operation_id reason", "", null);
        add(rules, Type.INCIDENT, "server.resolution.failure", "server_instance_id match_id stage failure_kind",
            "cascade_candidates cascade_events pending_batches pending_effects prompt_candidates", null);
        add(rules, Type.INCIDENT, "server.photography.failure", "stage operation_id", "", null);
        add(rules, Type.INCIDENT, "process.initialization_failed", "component", "", null);
        for (String category : fields("relay.supervisor.failed relay.catalogue.failure relay.transport.failure"))
            add(rules, Type.INCIDENT, category, "component service relay_operation route", "", null);
        return Map.copyOf(rules);
    }

    private static void add(Map<String, Rule> rules, Type type, String category, String context, String numbers, String extensions) {
        rules.put(category, new Rule(type, fields(context), fields(numbers), extensions));
    }

    private static java.util.Set<String> fields(String values) {
        return values.isEmpty() ? java.util.Set.of() : java.util.Set.of(values.split(" "));
    }

    static void validateObservation(UUID id, long unixMillis, String category, Map<String, String> context, TelemetryNumbers numbers) {
        validate(Type.OBSERVATION, id, unixMillis, category, context, numbers);
    }

    static void validateOperation(UUID id, long unixMillis, String category, Map<String, String> context, TelemetryNumbers numbers) {
        validate(Type.OPERATION, id, unixMillis, category, context, numbers);
        if (!context.containsKey("operation_id")) throw new IllegalArgumentException("Missing operation identity");
        if (category.equals("client.operation") && (!context.containsKey("stage") || !"UI_OPEN".equals(context.get("stage"))
                && (context.containsKey("requested_surface") || context.containsKey("content_source") || context.containsKey("background_source")
                    || context.containsKey("end_reason") || numbers.integers().keySet().stream().anyMatch(key -> key.contains("_to_")))))
            throw new IllegalArgumentException("Missing operation stage or invalid UI milestone");
    }

    static void validateIncident(UUID id, long unixMillis, String category, Map<String, String> context, TelemetryNumbers numbers) {
        validate(Type.INCIDENT, id, unixMillis, category, context, numbers);
        if (category.equals("client.error") && !context.containsKey("failure_point")
                || category.equals("client.anomaly") && !context.containsKey("signal")
                || category.equals("client.frame_stall") && !context.containsKey("detector_kind"))
            throw new IllegalArgumentException("Missing incident classification");
        if ("SUSTAINED_BUDGET".equals(context.get("detector_kind"))
                && (!"OVER_BUDGET".equals(context.get("sustained_evidence"))
                    || numbers.integers().getOrDefault("target_budget_nanos", 0L) <= 0))
            throw new IllegalArgumentException("Missing sustained degradation evidence");
    }

    private static void validate(Type type, UUID id, long unixMillis, String category, Map<String, String> context, TelemetryNumbers numbers) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(numbers);
        var rule = category == null ? null : RULES.get(category);
        if (rule == null || rule.type() != type || unixMillis < 0 || unixMillis > Long.MAX_VALUE / 1_000_000L
                || context.size() + numbers.attributes().size() > 128 || !rule.context().containsAll(context.keySet()))
            throw new IllegalArgumentException("Invalid telemetry record");
        context.forEach((key, value) -> {
            if (!validContext(key, value) || numbers.integers().containsKey(key) || numbers.decimals().containsKey(key))
                throw new IllegalArgumentException("Invalid telemetry context");
        });
        numbers.attributes().forEach((key, value) -> {
            if (!rule.numbers().contains(key) && (rule.extensions() == null || !key.matches(rule.extensions())))
                throw new IllegalArgumentException("Invalid telemetry measurement");
            if (((Number) value).doubleValue() < 0 && !java.util.Set.of("start_nanos", "end_nanos", "monotonic_anchor_nanos", "heap_max_bytes", "value").contains(key))
                throw new IllegalArgumentException("Negative telemetry measurement");
        });
    }

    private static boolean validContext(String key, String value) {
        return switch (key) {
            case "operation_id", "parent_operation_id", "match_id", "diagnostic_session", "context_id", "server_instance_id" ->
                value.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
            case "configuration_revision", "connection_generation", "window_width", "window_height", "render_distance", "frame_limit",
                "heap_used_bytes", "heap_max_bytes", "gc_collections", "gc_collection_millis", "diagnostics_dropped", "frames_observed",
                "eligible_frames_observed" -> nonnegative(value);
            case "component" -> value.matches("client|game_server|relay|process");
            case "service" -> value.matches("CATALOGUE|TRANSPORT");
            case "relay_operation" -> value.matches("START|SERVE|SUPERVISE|CLOSE");
            case "route" -> value.matches("READINESS|MAP_FAMILIES|MAP_INDEX|MAP_RELEASE|MAP_PACKAGE|MAP_PREVIEW|MAP_MEDIA|UNKNOWN");
            case "catalogue_result" -> value.matches("SUCCESS|NOT_MODIFIED|INVALID|UNAVAILABLE|WRITE_FAILED|OVERLOADED");
            case "runtime" -> value.equals("server");
            case "histogram_schema" -> value.equals("log2_ns_v1");
            case "duration_histogram_schema" -> value.equals("frame_ns_v1");
            case "displacement_histogram_schema" -> value.equals("metres_0.1_0.5_1_5_20_v1");
            case "stack_summary_schema" -> value.equals("space_saving_64_v1");
            case "policy_version" -> value.equals("1");
            case "schema" -> value.equals("3");
            case "boundary" -> value.equals("approximate_cumulative");
            case "workload" -> WORKLOADS.contains(value);
            case "stage" -> STAGES.contains(value);
            case "counter" -> COUNTERS.contains(value);
            case "gauge" -> GAUGES.contains(value);
            case "signal" -> SIGNALS.contains(value);
            case "failure_point" -> FAILURE_POINTS.contains(value);
            case "navigation_reason" -> NAVIGATION_REASONS.contains(value);
            case "decision" -> VOICE_DECISIONS.contains(value);
            case "interval" -> value.matches("SOLVE_QUEUE|SOLVE_EXECUTION|SOLVE_APPLY|ENDPOINT_AGE|GEOMETRY_AGE|AUDIO_CALLBACK");
            case "scope" -> value.matches("process_shared|scoped|legacy_or_client");
            case "coverage" -> value.matches("disjoint_retained_events|complete|incomplete");
            case "domain" -> value.matches("execution|queue_wait|wall|apply_wait|result_age");
            case "transport_component" -> value.matches("GUEST_PIPE|HOST_PIPE|GUEST_VOICE|HOST_VOICE|VOICE_INBOX|RELAY_PIPE");
            case "direction" -> value.matches("INBOUND|OUTBOUND|FIRST_TO_SECOND|SECOND_TO_FIRST");
            case "operation" -> value.matches("TELEPORT|RESTORE|PULL");
            case "night_rejection" -> value.matches("NONE|WRONG_DIMENSION|OUTSIDE_ROOM|SEGMENT_CROSSING");
            case "sustained_state" -> value.matches("UNKNOWN|HEALTHY|DEGRADED");
            case "sustained_evidence" -> value.matches("INSUFFICIENT|WITHIN_BUDGET|OVER_BUDGET");
            case "detector_kind" -> value.matches("RELATIVE_FRAME|SUSTAINED_BUDGET");
            case "frame_budget_source" -> value.matches("unknown|configured_cap");
            case "work_origin" -> value.matches("current|stale_connection");
            case "room_surface" -> value.matches("PRIVATE_ROOM|PREPARING_MATCH|ACTIVE_PARTICIPANT|ACTIVE_OBSERVER|PUBLIC_LOBBY");
            case "startup_stage" -> value.matches("WAITING|PREPARING|MATCH_ACTIVE|RETURNING|RECOVERING|CLOSING");
            case "panorama_state" -> value.matches("FALLBACK|READY|REPLACING");
            case "map_operation_stage" -> value.matches("IDLE|QUEUED|AUTHENTICATING|DOWNLOADING|VERIFYING_ARCHIVE|EXTRACTING|VALIDATING_CONTENT|PROMOTING_CACHE|READY_TO_COMMIT|COMMITTING|COMPLETED|CANCELLED|FAILED");
            case "voice_state" -> value.matches("DISCONNECTED|DISABLED|MUTED|CONNECTED|TALKING");
            case "voice_activation_mode" -> value.matches("VOICE|PUSH_TO_TALK|UNAVAILABLE");
            case "launch_mode" -> value.matches("HOST_SELECTED|RESUME_PROFILE");
            case "selection_matches", "sprinting", "moving", "focused", "vsync", "fullscreen", "stack_truncated" -> value.matches("true|false");
            case "screen" -> value.matches("menu|editor|world|loading");
            case "phase", "mechanical_phase" -> value.matches("NO_MATCH|STARTING|MORNING|FREE_DAY|MEETING|RETURN_HOME|NIGHT_SELECTION|NIGHT_RESOLUTION|GAME_END");
            case "requested_surface" -> value.matches("book|inventory|shop|setup");
            case "content_source" -> value.matches("cached|pending");
            case "background_source" -> value.matches("fallback|custom|paper|unknown");
            case "end_reason" -> value.matches("ready|user_cancelled|superseded|scope_changed|rejected|timed_out|failed");
            case "watchdog_outcome" -> value.matches("shutdown|recovered");
            case "failure_kind" -> value.matches("CANDIDATE_LIMIT_EXCEEDED|EVENT_LIMIT_EXCEEDED|DISPATCH_FAILED|ADMIN_MUTATION_FAILED|EFFECT_APPLICATION_FAILED");
            case "thread_state" -> value.matches("NEW|RUNNABLE|BLOCKED|WAITING|TIMED_WAITING|TERMINATED");
            case "storage_state" -> value.matches("UNINITIALIZED|IN_MEMORY|DURABLE|MEMORY_ONLY|LOCK_UNAVAILABLE|DEGRADED|DEGRADED_DIRECTORY_DURABILITY|DEGRADED_STATE_RECOVERY|DEGRADED_SPOOL_CONTENTS|UNSUPPORTED_SPOOL_STATE");
            case "runtime_state" -> value.matches("COLLECTING|LOCAL_ONLY|CONFIGURATION_FAILED|DRAIN_INCOMPLETE|CLOSED_WITH_PENDING|CLOSED");
            case "reason" -> REASONS.contains(value);
            case "fingerprint" -> value.matches("[0-9a-f]{64}|veiled\\.client\\.(manual|test_upload|anomaly\\.[a-z_]+|frame_stall\\.[A-Z_]+)");
            case "build", "release", "minecraft", "loader", "java", "java_vendor", "os", "arch", "gpu_vendor", "gpu_name", "gpu_driver",
                "graphics_backend", "transparency" -> value.length() <= 180 && value.chars().noneMatch(Character::isISOControl);
            default -> false;
        };
    }

    private static boolean nonnegative(String value) {
        try { return !value.isEmpty() && value.chars().allMatch(ch -> ch >= '0' && ch <= '9') && Long.parseLong(value) >= 0; }
        catch (NumberFormatException invalid) { return false; }
    }

    private static final java.util.Set<String> WORKLOADS = fields("WORLD PRIVATE_JOINING PRIVATE_ROOM ROLE_BOOK LETTERS MAP_CATALOGUE "
        + "MAP_PREVIEW ROOM_OPTIONS VOICE_SETTINGS PHOTOGRAPH ACTION OTHER "
        + "INELIGIBLE MATCH_SUMMARY MATCH_HISTORY");

    private static final java.util.Set<String> STAGES = fields("CLIENT_TICK UI_OPEN UI_MENU_BIND_WAIT UI_MODEL_UPDATE VOICE_TICK VOICE_CHUNK_INVALIDATION "
        + "VOICE_CAPTURE VOICE_FINALIZE NAVIGATION_OBSTACLES MAP_TEXTURE_MAINTENANCE PHOTO_PREPARE PHOTO_CAPTURE "
        + "PHOTO_ENCODE PANORAMA_EXTRACT PANORAMA_DRAW_SUBMIT PANORAMA_UPLOAD BOOK_EXTRACT LETTERS_EXTRACT "
        + "MAP_CATALOGUE_LOOKUP HOST_PREPARATION HOST_START HOSTED_MAP_OPERATION CLIENT_MAP_AUTHENTICATION_WAIT CLIENT_MAP_DOWNLOAD_WAIT "
        + "CLIENT_MAP_ARCHIVE_VERIFICATION_WAIT CLIENT_MAP_EXTRACTION_WAIT CLIENT_MAP_VALIDATION_WAIT CLIENT_MAP_PROMOTION_WAIT CLIENT_MAP_COMMIT_WAIT RECAP_DECODE "
        + "RECAP_LAYOUT RECAP_SUMMARY_EXTRACT RECAP_HISTORY_EXTRACT RECAP_BALLOT_TOOLTIP MAP_EDITOR_VALIDATE ROSTER_COMPILE "
        + "ROSTER_FEASIBILITY ROSTER_PUBLIC_ANALYSIS ROSTER_SYNERGY ROSTER_CONTRACT_SEARCH ROSTER_VIEW_PROJECT COMMAND_CAPABILITIES "
        + "CLIENT_DIAGRAM_BUILD SERVER_TICK SERVER_VEILED_TICK SERVER_QUEUED_TASKS MAP_PUBLICATION SERVER_WAITING_PERSISTENCE "
        + "SERVER_HOSTED_PERSISTENCE SERVER_PHOTOGRAPH_COMPLETIONS SERVER_MATCH_RECAP FINAL_HISTORY_PROJECTION SERVER_MATCH_TERMINATION SERVER_FAILED_START_CLEANUP SERVER_DETACHED_CLEANUP "
        + "SERVER_CLIENT_STATE_RECONCILIATION SERVER_PARTICIPANT_NETWORK SERVER_OPTIONAL_PANORAMA SERVER_OPTIONAL_ASSET_DELIVERY SERVER_MAP_SELECTION_PROGRESS SERVER_ACTIVE_BOOK_REFERENCE SERVER_WAITING_CONFINEMENT "
        + "SERVER_WAITING_VOICE SERVER_ITEM_THROWS SERVER_LOBBY_CARTOGRAPHY SERVER_WORLD_HOST SERVER_PUBLIC_LOBBY SERVER_SCENE_TRANSITIONS "
        + "SERVER_MAP_SERVICES SERVER_MATCH_STARTUP SERVER_PREVIEWS SERVER_CONNECTIONS SERVER_OBSERVER_COORDINATION SERVER_LOBBY_ACCESS_PUBLICATION "
        + "SERVER_PUBLISHED_CARTOGRAPHY SERVER_INVENTORY_ENFORCEMENT SERVER_PAUSE_MOVEMENT SERVER_MATCH_PUBLICATION_RETRY SERVER_WAITING_CONFIGURATION SERVER_PORTALS "
        + "SERVER_MAP_BOUNDARY SERVER_ACOUSTICS SERVER_COMMAND_VISIBILITY SERVER_WAITING_COMMAND_VISIBILITY SERVER_ACTIVE_MATCH SERVER_NEXT_TICK_WAIT "
        + "SERVER_NEXT_TICK_EXECUTION RULE_RESOLUTION SERVER_EDITOR_PREPARATION_WAIT SERVER_EDITOR_PREPARATION_EXECUTION ROSTER_PREPARE RUNTIME_CREATE "
        + "TEMPLATE_VERIFY TEMPLATE_COPY TEMPLATE_FLUSH DIMENSION_ATTACH RUNTIME_SNAPSHOT_FLUSH RUNTIME_SNAPSHOT_SAVE "
        + "RUNTIME_EXPLICIT_SAVE RUNTIME_RELEASE RUNTIME_LEVEL_CLOSE STORAGE_CLOSE "
        + "DEFERRED_CLEANUP CHUNK_PREPARE CHUNK_INITIAL_READINESS CHUNK_PHASE_READINESS CHUNK_BACKGROUND_PREPARE ACOUSTIC_ARTIFACT_READ "
        + "ACOUSTIC_ARTIFACT_WRITE POSITION_PLAN_BUILD ROOM_BORDER_REMOVAL SESSION_CREATE PARTICIPANT_INITIALIZE PARTICIPANT_TELEPORT PARTICIPANT_SAVE "
        + "CLIENT_READINESS MATCH_ACTIVATE ACOUSTIC_SECTION_CAPTURE ACOUSTIC_CLASSIFY ACOUSTIC_BUILD_ROOMS ACOUSTIC_RUNTIME_SEARCH "
        + "ACOUSTIC_RUNTIME_TICK ACOUSTIC_AUDIO_PENDING ACOUSTIC_TERMINAL_TRAVERSAL ACOUSTIC_TERMINAL_MIX_PUBLICATION "
        + "NAVIGATION_COMPILE NAVIGATION_ARTIFACT_WRITE NAVIGATION_ARTIFACT_READ NAVIGATION_SEARCH NAVIGATION_OBSTACLE_CAPTURE "
        + "NAVIGATION_DSTAR_INITIAL NAVIGATION_DSTAR_REPAIR NAVIGATION_DIAGONAL_PREPARATION NAVIGATION_SMOOTHING VIEW_PUBLIC_BUILD VIEW_PRIVATE_BUILD "
        + "NETWORK_PAYLOAD_SEND NETWORK_PAYLOAD_ENCODE CLIENT_ROOM_PACKET_APPLY CLIENT_PUBLIC_VIEW_APPLY CLIENT_PRIVATE_VIEW_APPLY CLIENT_CLOCK_APPLY "
        + "PHOTO_WRITE PHOTO_READ PHOTO_DELETE PHOTO_COMPLETION CREATING_RUNTIME LOADING_CHUNKS "
        + "LOADING_ACOUSTICS SCANNING_ACOUSTICS BUILDING_ROOMS VALIDATING_ACOUSTICS REMOVING_ROOM_BORDERS VALIDATING_PORTALS "
        + "PREPARING_SESSION INITIALIZING_PARTICIPANTS WAITING_FOR_CLIENTS READY FAILED CANCELLED "
        + "HANDING_OFF_VOICE");

    private static final java.util.Set<String> COUNTERS = fields("ACOUSTIC_ROUTING_REUSES SERVER_NEXT_TICK_SUBMITTED SERVER_NEXT_TICK_COMPLETED SERVER_NEXT_TICK_FAILED SERVER_NEXT_TICK_CLEARED RULE_CANDIDATES_PROCESSED "
        + "RULE_PUMP_DEFERRED RULE_PUMP_PROMPT_WAIT RULE_PUMP_FAILED MOVEMENT_WINDOW_DROPPED COMPLETED_OPERATION_EXPORT_LOST ROSTER_QUERIES "
        + "ROSTER_CACHE_HITS ROSTER_FILL_CALLS ROSTER_SEARCH_NODES ROSTER_ANALYSIS_HITS ROSTER_ANALYSIS_MISSES ROSTER_ANALYSIS_EVICTIONS "
        + "ROSTER_ANALYSIS_INVALIDATIONS ACOUSTIC_CAPTURED_SECTIONS ACOUSTIC_REUSED_SECTIONS ACOUSTIC_ARTIFACT_CACHE_HITS ACOUSTIC_SEARCH_REQUESTS ACOUSTIC_CACHE_HITS "
        + "ACOUSTIC_CACHE_MISSES ACOUSTIC_CACHE_EVICTIONS ACOUSTIC_NODES_VISITED ACOUSTIC_INCOMPLETE_SNAPSHOTS ROOM_BORDERS_REMOVED NETWORK_PUBLIC_VIEW_BYTES "
        + "PORTAL_REPAIR_UNITS_EXAMINED PORTAL_REPAIR_UNITS_CHANGED "
        + "NETWORK_PRIVATE_VIEW_BYTES NETWORK_CLOCK_BYTES CLIENT_PACKETS_RECEIVED CLIENT_PACKETS_STALE_CONNECTION CLIENT_PACKET_HANDLERS_COMPLETED CLIENT_PACKET_HANDLERS_FAILED "
        + "CLIENT_MATCH_VIEWS_PUBLISHED CLIENT_MATCH_VIEWS_RETAINED_OR_REJECTED NAVIGATION_CANDIDATE_COLUMNS NAVIGATION_VALID_LANDINGS NAVIGATION_GRAPH_NODES NAVIGATION_GRAPH_EDGES "
        + "NAVIGATION_OBSTACLE_CACHE_HITS NAVIGATION_ROUTE_CACHE_HITS NAVIGATION_UNREACHABLE_CACHE_HITS NAVIGATION_SEARCH_FAILURES NAVIGATION_DSTAR_INITIAL_SEARCHES NAVIGATION_DSTAR_REPAIRS NAVIGATION_DSTAR_EXPANSIONS "
        + "NAVIGATION_DSTAR_INCOMPLETE_TASKS NAVIGATION_EDGE_COST_CHANGES NAVIGATION_DIAGONAL_EDGES NAVIGATION_SMOOTHING_CHECKS NAVIGATION_ROUTE_REBUILDS GEOMETRY_CACHE_EVICTED_SECTIONS "
        + "CHUNK_INITIAL_READY CHUNK_PHASE_READY CHUNK_BACKGROUND_READY CHUNK_BACKGROUND_FAILURES ACOUSTIC_WORKER_REJECTIONS ACOUSTIC_MATCH_MICROPHONE_PACKETS "
        + "ACOUSTIC_PENDING_MICROPHONE_PACKETS");

    private static final java.util.Set<String> GAUGES = fields("GEOMETRY_CACHE_RETAINED_SECTIONS ACOUSTIC_FIELDS_PENDING ACOUSTIC_FIELD_CACHE_BYTES PEAK_HEAP_BYTES SERVER_NEXT_TICK_PENDING ROSTER_FEASIBILITY_CACHE_ENTRIES "
        + "ACOUSTIC_ACTIVE_FIELD_BYTES ACOUSTIC_COMPLETION_FIELD_BYTES ACOUSTIC_OPTIONAL_FIELD_BYTES "
        + "ROSTER_ANALYSIS_CACHE_ENTRIES");

    private static final java.util.Set<String> SIGNALS = fields("UNEXPECTED_SCREEN_REPAIR HOST_COMPLETION_REPLACED_CHILD MAP_INTENT_MISMATCH PANORAMA_POSE_DISCONTINUITY");

    private static final java.util.Set<String> FAILURE_POINTS = fields("CLIENT_CRASH UI_OPEN HOST_PREPARATION MAP_CATALOGUE_LOOKUP HOSTED_MAP_OPERATION VOICE_SOLVER "
        + "NAVIGATION_SEARCH NAVIGATION_ARTIFACT PHOTO_READBACK_SUBMIT PHOTO_READBACK_PROCESS PHOTO_ENCODE PHOTO_UPLOAD "
        + "PHOTO_VIEWER RECAP_TRANSFER RECAP_DECODE");

    private static final java.util.Set<String> NAVIGATION_REASONS = fields("USER_OPEN USER_BACK SERVER_SURFACE CAPABILITY_CHANGED HOST_START_COMPLETED SHORTCUT "
        + "SVC_RETURN RECONCILE DISCONNECT");

    private static final java.util.Set<String> VOICE_DECISIONS = fields("MICROPHONE_ALLOWED MICROPHONE_MUTED MICROPHONE_NON_TRANSMITTING MICROPHONE_MISSING_ENDPOINT_DENY MICROPHONE_ALLOWED_MISSING_CONTRIBUTION MICROPHONE_ALLOWED_STALE_CONTRIBUTION "
        + "MICROPHONE_ALLOWED_PENDING_ACOUSTICS MUTED NON_TRANSMITTING MISSING_ENDPOINT_ALLOW MISSING_ENDPOINT_DENY ROOM_ALLOW "
        + "ROOM_DENY NON_PROXIMITY_ALLOW NON_PROXIMITY_DENY PROXIMITY_ALLOW PROXIMITY_DENY SOLVE_ACCEPTED "
        + "SOLVE_STALE_GENERATION SOLVE_STALE_GEOMETRY SOLVE_ABSENT_SPEAKER SOLVE_CANCELLED SOLVE_FAILED");

    private static final java.util.Set<String> REASONS = fields("HARD_ASSIGNMENT ASSIGNMENT_GRACE_EXPIRED ASSIGNMENT_PULL PLAY_AREA_PULL PLAY_AREA_RESTORE FORCED_ASSIGNMENT SUMMARY_FAILED SHUTDOWN REMOTE_EOF READ_TIMEOUT WRITE_DEADLINE IO_FAILURE "
        + "CONTROL_LOST RETURN CONTENT DESTINATION CONNECTION ROLE "
        + "TERM TEMPLATE REBUILT CACHED WAITING PRESENTING "
        + "SUSPENDED ACKNOWLEDGED CANCELLED TIMED_OUT FAILED UNEXPECTED "
        + "SESSION_REPLACED SESSION_CLOSED WRONG_DIMENSION OUTSIDE_ROOM SEGMENT_CROSSING NOT_READY "
        + "EXPIRED UNSUPPORTED UNAUTHORISED BUSY");

    static void incident(IncidentKind kind, CaptureOrigin origin, Map<String, String> context,
            java.util.List<TelemetryIncident.Failure> failures) {
        boolean valid = switch (kind) {
            case ERROR -> switch (origin) {
                case HANDLED_FAILURE, TERMINAL_INITIALIZATION_FAILURE, TERMINAL_CLIENT_CRASH, TERMINAL_SERVICE_FAILURE -> true;
                default -> false;
            };
            case FRAME_STALL, ANOMALY -> origin == CaptureOrigin.DIAGNOSTIC_SIGNAL;
            case WATCHDOG -> origin == CaptureOrigin.WATCHDOG_SAMPLE;
            case USER_REPORT -> origin == CaptureOrigin.USER_ACTION;
            case CONNECTION_TEST -> origin == CaptureOrigin.USER_ACTION && failures.isEmpty() && !context.containsKey("match_id");
        };
        if (!valid) throw new IllegalArgumentException("Invalid incident origin");
    }
}
