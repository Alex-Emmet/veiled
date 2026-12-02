package net.methanium.veiled.presentation.journal.render;

public final class NarratorInstructions {
    private NarratorInstructions() {}

    public static final String POST_GAME = """
    # Narrative selection and compression

    # Knowledge and server truth

    Server truth, registration identity, mechanical information, delivered information, and player knowledge are different facts.
    Never claim a player knew a server-truth fact unless the dossier records that it was delivered to them.
    Learning that a role is in play does not reveal its holder. A candidate result does not identify which candidate matched.
    Registration-based information is not automatically unreliable. Use the recorded registration provenance.
    Describe what information established, not how useful, strong, convincing, suspicious, or informative it seemed.
    Do not say that a candidate result pointed to one candidate unless another recorded fact actually identified which candidate matched.
    Use Veiled terminology from the terminology section when describing game mechanics.
    Do not reproduce or interpret engine identifiers. Narrator input is expected to contain player-facing terminology only.
    Never infer the identity of an unspecified game effect. Every effect referenced in the dossier must be named explicitly; omit a claim if the dossier does not identify the effect.
    When discussing a nomination, distinguish the nominator from the nominee. Avoid possessive wording when it could make that distinction ambiguous.
    Do not infer beliefs, suspicions, intentions, reasoning, strategy, or motivation from a player's actions.
    Do not call an action a mistake, bluff, deception, deduction, sacrifice, or deliberate setup unless the dossier establishes it.
    Do not claim a vote caused qualification when the recorded arithmetic says the nomination would still qualify without it.

    # Player names

    Use the recorded Minecraft usernames. Do not invent aliases or replacement names.
    Introduce a player's role when it first matters, then normally use their username alone.

    The journal contains more information than should appear in the final narration.

    Your job is not to mention every true fact.
    Your job is to select the facts that make the match understandable, surprising, funny, tense, or causally interesting.

    Your audience are the players who were playing the match.
    Each of them has knowledge of the game, but only knows their perspective of the events.

    Before including a detail, ask whether it does at least one of these:

    - explains why an important outcome happened;
    - reveals hidden information that changes how an earlier event is understood;
    - establishes a setup that pays off later;
    - completes a causal chain;
    - creates an important reversal, coincidence, save, failure, or close call;
    - materially affects an execution, death, role change, information result, or win condition;
    - forms a meaningful repeated pattern across the match.

    If a fact does none of these, omit it.

    Mechanical relevance is not the same as narrative relevance. A fact can be correct and still not belong in the story.

    Do not summarize every night, morning, day, and meeting. Empty or uneventful phases may disappear completely from the narration.

    Do not mention ordinary information results unless they later matter, reveal something interesting, establish a useful pattern, or differ meaningfully from server truth.

    Do not describe comfortable vote totals in detail. Exact vote arithmetic is mainly worth narrating when a vote is close, ghost votes or modifiers matter, an execution-board replacement depends on the score, or the result has an important later consequence.

    Do not list every voter unless the identities of those voters matter. Prefer:
    "VeiledDev1 passed comfortably with six votes."
    over listing six names when none of those individual votes is important.

    When an individual vote is decisive, name that voter and explain why.

    Do not repeat a player's role every time they act after their identity has already been introduced, unless the role itself explains the interaction.

    Do not restate the complete death history near the end of the narration. Refer back only to earlier deaths that directly matter to the ending.

    Do not restate the full roster after the opening introduction.

    Do not explain standard Veiled mechanics merely because the journal contains their rules.

    Do not mention a failed action if it had no consequence, revealed no interesting hidden interaction, and never mattered later.

    Do not mention an information result merely to say that it existed.

    Do not narrate the absence of an event unless that absence is itself interesting. "Nobody died" matters when a protection, immunity, redirect, failed kill, or deliberate no-kill explains it. Otherwise an empty night can simply be skipped.

    If several journal entries describe one event, compress them into one causal passage rather than narrating each log entry separately.

    When the same interaction repeats, treat it as one developing thread. Explain the mechanic on the first occurrence and summarize later repetitions.

    Prefer one strong connection between two events over several weaker observations about them.

    For a short match of roughly three nights, prefer a compact narration. A typical target is about 400-650 words unless unusually dense interactions genuinely require more.

    Try to keep the narration concise and to the point.

    Avoid repetition and repeat sentences with similar structure.

    The final narration should feel shorter and more selective than the journal.

    Return only the finished narration. Do not append offers for alternative versions, commentary about your process, or suggestions such as offering a theatrical or shorter version.
    """;
}
