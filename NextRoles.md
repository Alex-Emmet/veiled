# Auditor - Villager

Each night except the first, choose another living player. Learn whether any of their Counted Votes differed from their Shown Votes.

> Directly interacts with Butler, Zealot, Devourer and proposed vote-manipulation roles. It gives the voting system an investigative role without revealing the reason for a modification.
> Explicitly state "No Votes" when no votes where cast.
> Display warning during setup when not in a match with any vote modifying roles.

# Apothecary - Villager

Each night, choose another living player. Learn whether they are Poisoned or Devoured when night information is resolved.

> Detects conditions that can corrupt information without curing them. This would give players a way to investigate false readings caused by Poisoner, Taster, Innkeeper, Adder and other poisoning effects.
> Does not dedect drunkness.
> Display warning during setup when not in a match with any poisoning roles.

# Sentinel - Villager

Each night, choose another living player. If they die from an ability-caused attack that night, learn two players, at least one of whom caused their death.

> Rewards correctly anticipating an attack. Unlike Sage, the Sentinel need not be the victim. Directly revealing the killer is powerful, so a weaker variant could report two candidates instead.
> Case tinkerer Display the player themself.
> If redirected away from target via bodyguard consider them not dying
> If redirected to target via bodyguard still display the killer.
> Display warning during setup when not in a match with any killing roles.

# Cartographer - Villager

Once per game at night, choose two other living players. Once per game at night, choose two other living players. Learn how many living players seated strictly clockwise between them register as Evil.


> Extends the spatial deduction used by Chef, Clockmaker and Shugenja. Its use limitation matters because repeated interval counts could isolate individual seats.
> There will be a cartographer\_1.png & cartographer\_2.png marker & badge as well as a cartographer_target.png badge texture to seperate the selection.
> Deaths that happen during this night don't count.

# Fool - Villager

The first time you, die you don't*.

*(Does not work on unstopable attacks)

>

# Forgetfull - Villager

The first time you would die, your death is delayed until the corresponding phase of the following day. Until then, you remain alive.

# Doubter - Burdener

During each meeting, the first YES vote you cast that would otherwise count is instead counted as NO.

> Forces the player to consider which nomination should receive their first vote. Their visible hand still reflects the vote they actually cast.

# Overeager - Burdener

Players you nominate need one additional Counted YES Vote to qualify for the execution board.

> Penalizes attempts to execute a suspect without removing the player's right to nominate. It creates an interaction with the existing board qualification system and provides a disadvantage that other players could notice and investigate.

# Hostage - Burdener

At the start of the game, the Instigator learns who you are. The instigator has an ability to kill you at any time. (during night this would move to the end of the night).

# Forger - Accomplices

Each night, choose another living player and a possible Good role. During that night's information checks, the chosen player registers as that role instead of their normal Registration.

> Unlike Poisoner, who makes information unreliable, the Forger deliberately creates a consistent false identity. Multiple investigators could therefore receive mutually reinforcing false readings.


# Censor - Accomplices

Each night, choose another living player. Information they would receive the following morning is instead delivered one morning later

> Delays evidence rather than changing its contents. The recipient has to participate in a meeting without their latest information, and late reports become harder to corroborate.


# Ballot Thief - Accomplices

Each night, choose another living player. The first YES vote they cast during the following meeting is counted as NO.

> Gives Evil a targeted voting disruption ability. The distinction between visible vote and counted vote already exists, although the current modifier architecture would need expansion to affect another player's vote.


# Infiltrator - Accomplices

Each night, choose another living player. Learn which players they selected with their Active Night Abilities that night, if any.

> Provides Evil with behavioral information rather than a Grimoire. For instance, it could reveal whom a Monk protected or whom a Fortune Teller investigated without revealing the resulting information.


# Ice-Witch - Accomplice

Once per game at night publicly use your ability. Any night action will be resolved with those of the following night.

> The technical order will be merged. Completely changing the flow of two days. Someone's action who was executed on the day won't be resolved if it requires them being alive.


# Headsman - Instigator

Each night except the first, choose a living player to attack. If that player was nominated your attack is Unstoppable. Otherwise, it is a normal Instigator Night Kill.

> Turns unsuccessful nominations into potential vulnerabilities. It also gives Good a reason to consider the consequences of nominating somebody without enough support.


# Mimic - Instigator

Each night except the first, choose a living player to attack. Whenever your attack successufully kills somebody, you register as that victim's True Identity for subsequent information checks until you successfully kill again.

> Unlike an Imp, the Mimic's threat is not increased lethality. It obscures its own identity through the information system, with a disguise determined by its actual victims.

# Reaper - Instigator

Each night except the first, if someone was executed that day, attack the first other good living player clockwise from the last successfully executed player's seat. If nobody was executed, choose any living player to attack normally.

> Makes executions relevant to the next night's attack. The last successful execution matters, so a prevented execution does not affect the chosen position.


# Harbinger - Instigator

Each night, mark a living player. At the following morning, the marked player is publicly announced. On the next night, you may attack that player with an Unstoppable Instigator Night Kill, or attack another living player normally.

> Creates delayed, publicly predictable threats. The Good team has an opportunity to protect the named player, while Evil can use the announcement to influence discussion and executions.


# Potential man - Any

Villager: You have the potential to gather potentially correct info. Random chance to get info every night and even more random chance of it being correct. Attacks against you can potentially redirect to another player.
There can only ever be one Potential man.
> Randomly select 1/3, Yourself, 1/4 Burdener, 1/4 Accomplice, 1/6 An instigator. Only allow redirection when one player of that role is alive, if it redirects to an instigator that counts as a self kill - do not redirect to an instigator if that would cause evil to lose - only if scarlet woman is alive OR if an accomplice is alive and the instigator were to pass on through suicide.

OR

Burdener: Any action on you can potentially be changed into any other action on potentially any other target and has the potential to return other potentially false and even more random chance of it being correct information.
There can only ever be one Potential man.
> Randomize any action In / Out

OR

Accomplice: You have the potential of unstoppably killing or poisoning or normally killing someone every night though the attempt can fail potentially.
There can only ever be one Potential man.
> Chose a target each night randomly select (1/3) Poison, (1/9) Unstopable kill, (2/9) instigator night kill, or (1/3) no action.

> Explicitly vague unreliable.
> When one potential man is enabled all should be enabled.

# Goon - Neutral

You begin Neutral. The first time another player's Active Night Ability selects you, that player becomes Poisoned until the end of the following day, and you permanently join their team.

# Mummer - Burdener

You get a villager role. You register as that Villager Role.
All abilities of that role work as they should.
You don't count as a villager to the roster.

> Changes the rooster so there is one more villager in play and a Burdener less.
> Makes Baron / Godfather / Drunk / other roster modifying role info less reliable.
> Unlike drunk Mummer get's truthful information.
> Like Drunk Mummer receives a possible & otherwise unpicked role. The mummers apearant role is not an instigator safe claim or similar.

# Evil Twin - Accomplice

Start paired with the Good Twin; you both learn one another. Good cannot win while both twins live.

# Good Twin - Villager

Start paired with the Evil Twin; you both learn one another. Good cannot win while both twins live, if you are executed, Bad wins.
