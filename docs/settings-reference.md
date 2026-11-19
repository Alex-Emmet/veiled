# Settings reference

Generated from `GameSettingCatalog` and `GameConfigs.standard()`. Regenerate with `bash gradlew generateConfigDocumentation`.

Map game defaults and waiting-room overrides support these identifiers. Waiting-room overrides take precedence. Durations accept `t`, `s`, or `m`. Tooltip keys are optional translations.

| Setting | Default | Scope | Label key |
| --- | --- | --- | --- |
| `morningTicks` | `2s` | match | `setting.veiled.morning_ticks` |
| `freeDayTicks` | `390s` | match | `setting.veiled.free_day_ticks` |
| `meetingPositioningTicks` | `30s` | match | `setting.veiled.meeting_positioning_ticks` |
| `meetingTicks` | `210s` | match | `setting.veiled.meeting_ticks` |
| `postNominationMinimumTicks` | `10s` | match | `setting.veiled.post_nomination_minimum_ticks` |
| `nominationReturnToSeatsTicks` | `20s` | match | `setting.veiled.nomination_return_to_seats_ticks` |
| `voterTurnMinTicks` | `2s` | match | `setting.veiled.voter_turn_min_ticks` |
| `voterTurnMaxTicks` | `4s` | match | `setting.veiled.voter_turn_max_ticks` |
| `voterTurnStepTicks` | `5t` | match | `setting.veiled.voter_turn_step_ticks` |
| `returnHomeTicks` | `30s` | match | `setting.veiled.return_home_ticks` |
| `nightMinimumTicks` | `10s` | match | `setting.veiled.night_minimum_ticks` |
| `positionCorrectionGraceTicks` | `5s` | match | `setting.veiled.position_correction_grace_ticks` |
| `configuredExecutionSlots` | `1` | match | `setting.veiled.configured_execution_slots` |
| `deadYesVoteLimit` | `2` | match | `setting.veiled.dead_yes_vote_limit` |
| `gameEndTicks` | `2s` | match | `setting.veiled.game_end_ticks` |
| `matchEndResultHoldTicks` | `1s` | match | `setting.veiled.match_end_result_hold_ticks` |
| `matchEndTitleLeadTicks` | `1s` | match | `setting.veiled.match_end_title_lead_ticks` |
| `matchEndEntryGapTicks` | `1s` | match | `setting.veiled.match_end_entry_gap_ticks` |
| `matchEndFinalHoldTicks` | `2s` | match | `setting.veiled.match_end_final_hold_ticks` |
| `endClearCost` | `10` | match | `setting.veiled.end_clear_cost` |
| `endOuterCost` | `50` | match | `setting.veiled.end_outer_cost` |
| `endFarLowPassAlpha` | `0.3` | match | `setting.veiled.end_far_low_pass_alpha` |
| `nominationDelayTicks` | `20s` | match | `setting.veiled.nomination_delay_ticks` |
| `executionPositioningTicks` | `5s` | match | `setting.veiled.execution_positioning_ticks` |
| `executionIntervalTicks` | `5s` | match | `setting.veiled.execution_interval_ticks` |
| `triggeredPromptTimeoutTicks` | `5s` | match | `setting.veiled.triggered_prompt_timeout_ticks` |
| `eventSplashTicks` | `3s` | match | `setting.veiled.event_splash_ticks` |
| `votingPopupTicks` | `1s` | match | `setting.veiled.voting_popup_ticks` |
| `maxNominationsByPlayer` | `3` | match | `setting.veiled.max_nominations_by_player` |
| `maxNominationsOfPlayer` | `3` | match | `setting.veiled.max_nominations_of_player` |
| `maxEarlyEndCallsByPlayer` | `1` | match | `setting.veiled.max_early_end_calls_by_player` |
| `earlyEndVoteTicks` | `5s` | match | `setting.veiled.early_end_vote_ticks` |
| `defenderVoiceGain` | `1.0` | match | `setting.veiled.defender_voice_gain` |
| `locatorBarMode` | `DOTS` | match | `setting.veiled.locator_bar_mode` |
| `generalDayNumber` | `0` | role general | `setting.veiled.general_day_number` |
| `hitmanTargetListLength` | `0` | role hitman | `setting.veiled.hitman_target_list_length` |
| `hitmanPublicTargetList` | `false` | role hitman | `setting.veiled.hitman_public_target_list` |
| `hitmanShowProgress` | `true` | role hitman | `setting.veiled.hitman_show_progress` |
| `hunterTrophyThreshold` | `0` | role hunter | `setting.veiled.hunter_trophy_threshold` |
| `devourerWinThreshold` | `0` | role devourer | `setting.veiled.devourer_win_threshold` |
| `plagueInfectionInterval` | `0` | role plaguebearer | `setting.veiled.plague_infection_interval` |
| `plagueSpreadBothDirections` | `false` | role plaguebearer | `setting.veiled.plague_spread_both_directions` |
| `martyrStartDay` | `0` | role martyr | `setting.veiled.martyr_start_day` |
| `demagogueExecutionThreshold` | `0` | role demagogue | `setting.veiled.demagogue_execution_threshold` |
| `provocateurCopiesNightInformation` | `true` | role provocateur | `setting.veiled.provocateur_copies_night_information` |
| `potentialActualActionDenominator` | `3` | role potential_man_villager | `setting.veiled.potential_actual_action_denominator` |
| `potentialAccuracyDenominator` | `3` | role potential_man_villager | `setting.veiled.potential_accuracy_denominator` |
| `potentialMutationDenominator` | `3` | role potential_man_burdener | `setting.veiled.potential_mutation_denominator` |
