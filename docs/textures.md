# Editing UI textures

Badge, selection marker, and seal sources are under `src/asset-source/veiled/`. The manifest at `src/asset-source/resources.tsv` maps each source to its packaged resource path. Other UI textures remain under `src/resources/assets/veiled/textures/gui/sprites/ui/`.
Replace the source PNG to change its artwork. Copied placeholders are independent files, not runtime aliases. Existing artwork was not overwritten.

## Markers and badges

- `badges/` contains 18×18 badges. Existing art fills the middle 12×12 and leaves a transparent 3-pixel border, which new badges may use. What a player knows appears without a background on the outer side of the chair, in up to two columns of three that overlap by three pixels.
- `ui/action_badges/` contains the 24×24 backgrounds for the viewer's own actions, which lie on the table in front of the seat with the badge in the middle. `draft` is amber for a choice that hasn't been sent and for the current nominee, `saved` is green, and `_open` adds the light edge of the action whose card is open.
- `ui/actions/` holds the 18×18 icons for nominations and the show of hands, with the same border. Action cards use these and the badges at native size.
- `selection_markers/` contains the earlier large markers. The seating table no longer draws them.

## Seats

`seats/` contains the 24×30 chairs. The face covers the 16×16 area at (4, 7). Chair color communicates a known role: `seat.png` is the default, `burdener.png`, `bad_seat.png` (Accomplice), `throne.png` (Instigator) and `lunatic.png` identify roles, and `empty.png` marks a free seat. `execution.png` is a 24×24 execution slot. The table itself is painted from the active resource pack's dark oak planks.

The Cartographer's two targets show the numbers 1 and 2 instead of an icon, and the rim between them lights up.

The role-specific protection badges have separate files:

- `protect.png` for the Monk selection.
- `protected.png` for generic Grimoire protection reports.
- `protect_bodyguard.png` for the Bodyguard selection.
- `protect_taster.png`, `protect_innkeeper.png`, and `protect_pardoner.png` for those selections.
- `hostes_protect.png` for the Hostess's current living neighbours. Only the Hostess receives this information. It does not confirm that protection succeeded.
- `revive.png` for the Professor's revival selection.

`plague.png` identifies current infections, visible privately to the Plaguebearer and in authorized Grimoire reports. `plague_target.png` identifies the Plaguebearer's selected target, which does not confirm infection.

Other badge files distinguish poison, curses, investigation, guesses, the Butler's master, Moonchild and Klutz choices, Advocate, Agitator, Fearmonger, Exorcist, Nightwatchman, and Devourer selections. `witch_curse.png` and `vote_curse.png` identify the corresponding Grimoire statuses. `generic.png` covers selections without a specialized presentation.

Grimoire poison and murder-target reports use `poisoned.png` and `murder_target.png`, separate from the `poison.png` and `kill.png` selection badges.

Adder uses `adder_poison.png` for its locked living target and active poison effects. When the delayed attack becomes due the following night, the previous target switches to `adder_kill.png` before resolution. Deaths attributed to that Adder retain the kill badge for the current round. A pending kill is not a guarantee of death; blocked attacks lose that badge after resolution. These reports are private to the Adder.

Tonight's choices keep their background until the night ends, including locked ones. Afterwards they are ordinary badges beside the chair.

Grimoire snapshots include badge information as well as statuses. The Spy's diagram uses only the latest received Grimoire for these reports, even during a later round. It does not merge old snapshots or reconstruct hidden badge state from live players. Cartographer areas, Hostess neighbours, and Adder poison/kill phases are captured in the snapshot.

All currently supported badge paths have PNGs. Where artwork did not exist, an existing badge was copied as a placeholder.

## Letter seals

Seals are 32×32 PNGs in `seals/`.

Initial information, daily information, safe claims, and team information are split into separate letters by their information source. Readings from different rounds stay together when they have the same source and letter category. Each source uses its own filename, for example:

- `spy_grimoire.png`
- `provocateur_copy.png`
- `provocateur_registration_report.png`
- `chef_info.png`
- `empath_info.png`
- `snitch_identity.png`
- `snitch_safe_claims.png`
- `instigator_safe_claims.png`
- `godfather_info.png`
- `prosecutor_target.png`

Every currently registered information source has a seal file. New source-specific seals initially copy the corresponding initial-information, daily-information, team, safe-claims, or prosecutor artwork.

Other letter seals remain independent:

- `hydra.png` for the public Hydra reveal.
- `hydra_instructions.png` for Hydra ability instructions.
- `heretic_reveal.png` for the public Heretic reveal.
- `ice_witch_deferred.png` for the Ice Witch's public deferred-night announcement.
- `public_announcements.png` for other public announcements.
- `team.png` for the evil-team roster, separate from role-specific team information.
- `your_role.png`, `roles.png`, `hitman.png`, and `summary.png` for their existing letters.
- Auxiliary letters currently have no producer and retain the roster seal as their default.

Edit each source-specific file independently. The superseded `day_info.png`, `initial_info.png`, `prosecutor.png`, `safe_claims.png`, and `auxiliary.png` files were removed after verifying that their artwork survives in retained copies.

## Proposed-role placeholders

`badges/cartographer.png` identifies living players strictly between the selected targets, clockwise from target 1 to target 2. After the night, the endpoints also get a plain badge.

Their information letters use `sentinel_info.png`, `cartographer_info.png`, `potential_man_info.png`, `goon_slot.png`, `goon_allegiance.png`, `twin_pair.png`, `hostage_identity.png`, `auditor_info.png`, `apothecary_info.png`, and `infiltrator_info.png` in `seals/`.
