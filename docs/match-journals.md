# Match journals during upgrade

Finish active matches and let their journal workers drain before replacing the server build. Existing journals stay in the game directory under `journals/` and remain readable as Markdown. Keep each journal and its `.narrative.md` companion under their original names. When moving to another installation, transfer those files as-is after the old process has stopped. Start new matches with the new build so their journals begin with a complete introduction. There is no data conversion.

If the server logs an incomplete journal, keep that file as the record of what was written. The log gives the first failed sequence and the last accepted, written and flushed sequences. The file can include material beyond the last confirmed flush. For recovery, verify each event against the available match records before transcribing it into a separate document. Some journal events, including phase headings and live choice messages, cannot be recovered reliably from the final recap alone.

## Recap archives

The server stores recaps in `<world>/veiled/recaps/`. New matches have a sealed H2 fact database and separately published participant and observer projections. The fact database contains private information, including mechanical readings and vote causes. Treat the whole archive directory as private server data.

On startup, the server resumes a staging directory once its sealed `facts.mv.db` exists. It reuses completed section checkpoints after checking their stored hashes. A staging directory with only `capturing-facts.mv.db` has an incomplete fact capture. Keep it for investigation and use any surviving journal and recap Markdown for manual retrieval. A failed attempt to resume remains in staging and is logged with its archive identity.

Format 2 page archives with the current section layout remain available in game to their captured participants. Their shared projection lacks a separate observer view and their encoded rows cannot supply the committed facts needed to create one. For manual retrieval of even older, unsupported archives, use the matching server and client build with the original world data after taking the current server offline, or consult the match's `journals/*.recap.md` when it exists. Share individual excerpts according to the original audience. The server does not import formatted recap or journal text as authoritative facts.
