# Remembered passages and cross-book connections — Quiet Read 0.9 lab
the owner's requested quiet graph, first intentionally conservative layer. A native selected passage can
be explicitly remembered via selection action. Validate exact single-block source against immutable
EPUB first. Store only edition SHA, ordered section, normalized paragraph/UTF16 span, exact-text SHA,
proof enum and insertion order. No raw copied prose, timestamps, reading timer, title, model output,
tracking of every page view, or automatic inference. Per-book bounded 64 records; a full ledger evicts
older automatic play evidence first (future), never an explicit mark; when only explicit marks remain, a new mark fails with clear limit UI and individual removal option. Audio
completion proof supported by reference ledger but NOT emitted by the application yet. Reading is not
equivalent to viewing; only actual explicit marks are used. Corrupt checksummed AtomicFile is rejected
rather than rewritten. Android no-backup app-private storage, view current book's marks and explicit
confirmed clear for that book only; no original book or existing position/bookmark change.
 
Source reconstruction reopens the immutable EPUB, parses selected reading section at most once per
batch, checks normalized paragraph offsets and exact SHA per receipt. A changed source/edition or
ambiguous selection fails closed. No saved quote copied into new storage. Earlier-evidence ordering
and overlapping span rejection have host tests; actual re-entry cue stays exact local prior-text,
not generated chapter recap.
 
"Related marks" is an explicit selection action, never a feed, alert, unsolicited prompt or automatic
AI. Consider latest eight marked books (not current book), at most eight explicit marks per edition.
Reconstruct each exact verified mark, retrieve only >=2 overlapping meaningful terms with deterministic
frequency-weighted ranking, accent-normalized English/Spanish words, up to three other books and
at most one result per edition. Show book title, reading-order section and shared terms, tap for exact
source excerpt, identify it as a possible connection, NEVER as verified agreement or contradiction.
No cross-book data goes to Nano/ChatGPT. This is lexical retrieval, not semantic synthesis. A later
opt-in source-cited synthesis may be requested with the exact previous mark and current selection.
 
Reference checks: EvidenceLedger 33 (scope, hash, no stored prose, duplicate, before-cursor,
overlap, corrupt/edition and eviction), MarkedConnections 13 (ignore nonmarked/same edition,
no one-word triggers, rank, accents, bounded). Actual Android-framework tests exercise import,
explicit marker receipt persistence and digest reconstruction, cross-book retrieval and clear;
physical native selection and current actual reading-position behavior still need device acceptance.
