Instigators:
| Name | Ability | Complexity | Stability |
|---|---|---|---| 
| Hitman | Each night, choose a living player to kill. You get told a target Villager/Burdener Role list. (Config, Default: Private) Either public at the bottom of the Role list or private to you. (Config, Default: Yes) You get told your progress. Once the list is completely filled, evil wins. | 3 | 2 |
| Hunter | Each night, choose a living player and guess their current registered role. A correct guess attacks them and records a Trophy; a wrong guess causes no attack. (Config, Default: Base Villager count) Accumulating X successful guesses gives Evil a win. | 4 | 3 |
| Devourer | Instead of killing, choose a living player to Devour. A Devoured player remains alive and seems normal but is removed from ordinary play: no voting, dud abilities, poisoned information. Killing the active Devourer releases every Devoured player. Evil wins when (Config, Default: Base Villager count) X living players are Devoured. | 2 | 1 |
| Scythe | On the first night, choose an anchor and a direction around the seating circle. From then on, your Instigator attack automatically moves to the next living seat in that direction. You no longer choose victims. When you die, the ability ends. (Moves on on failure.) (When passing on to Scarlet Woman they may choose again.) | 4 | 1 |
| Plaguebearer | (Config, 0 = first only, 1 = every night, 2 = every second night, every third night ..., when 2 allow on night 0 and then 2, when 3 allow on night 0 and then 3, so on) On the first night, infect a living player. Infection does not otherwise harm them. At the end of each day, infection spreads from infected players to neighboring living players (Config, Default: One player random left right, alternative: both). Evil wins when every living non-Evil player is infected. If the Plaguebearer dies, all infection is removed. Burdeners and Accomplices die when infected. | 3 | 2 |

Accomplices:
| Name | Ability | Complexity | Stability |
|---|---|---|---|
| Martyr | (Config) Get executed from day X (Config, Default: Good Team Starting Player count) onwards and evil wins. | 2 | 4 |
| Demagogue | (Config) If X different players you personally nominated are executed during the game, Evil wins. | 2 | 4 |
| Provocateur | Whenever you are nominated and survive to the next morning, you receive the roles of the players, that showed YES on you, register as and (Config) the information they received during the night. | 3 | 3 |
| Prosecutor | At the start of the game, learn a living non-Evil player. If that player is executed from a nomination you made, Evil wins. (Edgecase: A placed nomination holds after your death) | 2 | 4 |
| Turncoat | The following night of the first time an Evil player other than you is executed, choose a living Good player. If that player is later executed while you remain alive, Evil wins. | 3 | 3 |
| Heretic | Once per game, publicly name a possible role. If a player registering as that role is executed while you remain alive, Evil wins. | 3 | 3 |
