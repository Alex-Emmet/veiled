# Rules-resolution contract

## Execution and effects

An ability intent identifies the actor, ability instance and target. `AbilityExecutor` validates ownership, availability, suppression and the target policy, then applies the configured consumption timing. The role's `AbilityEffect` calculates an outcome and accumulates effects. Role implementations must express mutations through that accumulator rather than modifying the session directly.

`EffectResolver` accepts only successful resolutions for gameplay application. A failed resolution may deliver `PlayerNoticeEffect` feedback privately. It cannot publish notices, alter statuses or memory, grant knowledge, deliver observations, suppress abilities, place nominations, transform roles, revive players, execute players, protect or redirect attacks, schedule committed effects, record causal facts, or emit `AbilityResolved`. Invalid failed output is discarded and `AbilityExecutor` records `discarded_failed_ability_effects` in the server audit.

Success does not imply a nonempty effect list. Dud abilities using `NO_EFFECT` deliberately succeed with empty output. They consume `ON_SUCCESS` uses without disclosing the dysfunction. Poison makes `UNRELIABLE_INFORMATION` abilities unreliable but does not suppress other abilities unless their rules explicitly state otherwise. `ON_SELECTION`, `ON_LOCK` and `ON_RESOLUTION_ATTEMPT` retain their existing consumption boundaries even if later resolution fails. `UNRELIABLE_INFORMATION` abilities retain their domain and policy validation. Failure does not grant an exception to the gameplay-effect filter.

Successful effects apply by category: status removals, applications, causal facts, suppressions and notices, nomination placement, committed effects, transformations, revivals, role and ability memory, match memory, knowledge, executions, lethal attacks and defenses, observations, then `AbilityResolved` events. Effects within one batch are evaluated before that batch commits. These categories are not separate action transactions.

## Event ordering and completion

The coordinator processes event batches in queue order. Within a batch, automatic candidates are examined by event order, player seat and UUID, ability definition ID, then ability instance ID. The dispatcher retains its position and accumulated results across ticks. It applies those results once, only after the entire batch has been examined.

Generated events enter the same queue. Automatic cascades settle before prompted candidates open. Prompt layers resolve together after every answer or policy-controlled skip. Pending executions drain iteratively after the prompt layer, with their resulting events subject to the same cascade limits. Stability callbacks may enqueue more work. The coordinator processes that work iteratively and calls the callback once per transition into stability, never for an unchanged empty pump.

Position transitions and prompt timeouts continue while rule resolution waits. Phase advancement, night steps, win evaluation and new ability selections cannot overtake unsettled automatic work. Initial-night and evening transitions retain their continuations until the cascade settles.

Leaving a meeting segment can settle scheduled deaths and enqueue another cascade. The lifecycle rechecks the outcome and resolution status after this settlement before it advances the meeting or runs a pending continuation.

Reading the phase occurrence does not settle it. A retained transition captures its outgoing occurrence and scans scheduled deaths in commitment order under the resolution allowance. It takes ownership of each due death before removing it from the schedule. The complete batch changes life state together, then derived history and events settle before the transition continues.

## Work budgets and failures

Set these JVM properties before starting the server. Values count deterministic work, not elapsed time.

| Property | Default | Meaning |
| --- | ---: | --- |
| `veiled.resolution.candidatesPerTick` | 10000 | Maximum automatic candidate checks per server tick |
| `veiled.resolution.candidatesPerCascade` | 1000000 | Maximum candidate checks across the entire cascade |
| `veiled.resolution.eventsPerCascade` | 10000 | Maximum queued events across the entire cascade |
| `veiled.resolution.operationsPerTick` | 100000 | Maximum budgeted evaluation and application operations per tick |
| `veiled.resolution.operationsPerCascade` | 10000000 | Maximum budgeted operations across the entire cascade |

All values must be positive. The cascade candidate and operation allowances must each cover one tick's corresponding allowance. Checks that do not match a trigger still consume work. Calling the pump repeatedly in one tick does not replenish its allowance. A batch finishes candidate evaluation before starting application. Application can yield after committing individual effects, with later effects resuming in category order.

`ResolutionStatus` distinguishes stable, running, deferred, waiting-for-prompt and failed states. Exceeding a total limit records `resolution_failed`, including the last event, actor, ability and work counts. A failed cascade retains its diagnostic state and blocks phase progression. Effects already committed are not rolled back or presented as a completed chain. Inspect administrator memory diagnostics and the audit, then use `/veiled match stop` to abort the match.

## Visibility and projections

`ActionVisibility` controls disclosure of the chosen action. A private action can still cause a public death or nomination. Information visibility is independent of both.

`GameSession` owns action publication. `ViewInvalidation` coalesces publications during an authoritative mutation. Delayed target selection, clearing and passing update only the actor. Shared mechanical changes invalidate all participants conservatively, including memory that may alter public rules or another player's available actions. Knowledge and observation effects invalidate their recipients. Prompt completion may have public consequences and must not be treated as actor-only by default.

Public snapshots contain shared phase, seating, publicly revealed life state, roster, meeting, actions, parameters and outcome. Private snapshots contain role, abilities, targets, knowledge, prompts, team information, position instructions, nominations, early-end eligibility and private voting state. Even a public prompt's projection may differ by recipient. The actor's unrevealed life state belongs to the private snapshot.

Snapshots carry a match ID and increasing revision. Each private snapshot references the exact public revision it requires. The client combines only matching snapshots and ignores stale revisions and ended matches. Reconnection sends both snapshots before further private updates. Screens continue consuming the combined `PlayerGameView`.

## Memory, registration and appearance

Role and ability memory effects require a successful resolution. An information effect may use its existing `RoleMemoryEffectPolicy` to control writes under unreliability. That policy never overrides the failure filter. Match memory and committed effects also require success.

Role transformation uses `RoleService` through a transformation effect. Registration and appearance remain owned by their role modifier contracts. Query registration through `ResolutionContext.registration()` so provenance can be recorded. Historical registration snapshots stay immutable. Do not change appearance or registration by writing network views, and do not expose actual roles through public information domains unless the mechanic explicitly permits that disclosure.

## Roster feasibility

Role setup declares which additional identities are publicly reachable. The public roster closes over those declarations using the configured pool and the catalogue. The selected starting roster stays private. Snake Charmer's Lunatic expansion requires a configured Instigator, even when another declaration makes an Instigator publicly reachable.

Deterministic witness queries share a planner-local cache scoped to the immutable configuration and participant count. Exact modifier subsets remain distinct even when they yield identical counts. Setup pruning delegates to `RoleSetupConstraint.canComplete`. Player predicates and randomized generation bypass witness caching. `RosterPlanner.diagnostics()` reports queries, cache hits, fill calls, search nodes and scenario time.

Clockmaker's attainable minimum distances use an exact circle bound. With both groups present, a minimum distance of d needs at least d minus one empty seats on each of two group boundaries. Contiguous groups attain every distance from one through that bound. Exhaustive small-circle tests verify the full result set.

Night-step evaluation and prompt discovery share the automatic dispatch candidate allowance. A candidate consumes budget even when it does not match or cannot execute. Incomplete night evaluation keeps resolution unstable. Its staged role memory survives between slices, but the shared executor detaches that memory before returning. The engine commits a whole step after evaluation finishes. Prompt layers open together after discovery completes, and their timeout starts at opening.

This allowance bounds candidate checks, not elapsed time. One ability, target search, or effects commit can still take an entire tick. Facts retain actual append ticks. Rules that explicitly compare server ticks retain those comparisons, so slicing can change whether two events share a tick. Cancellation does not restore consumed uses or random draws.
