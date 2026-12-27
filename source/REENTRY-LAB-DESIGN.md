# Reading context without spoilers: 0.7 work-in-progress
The feature should remove cold-start friction without replacing the author's prose. First implementation
is extractive and local: exact previous source from the immutable EPUB, not a generated chapter summary.
Readium resource lookup maps matching href into reading-order index, bounded XHTML bytes (2 MiB),
Jsoup plain text from leaf paragraph/list/heading/pre/blockquote blocks after removing obvious hidden,
navigation, and footnote/reference elements. Normalized whitespace provides a canonical in-memory
UTF-16 span. Exact match to locator highlight, with conservative internal before/after disambiguation
if duplicated. If missing, ambiguous, cross-block, oversized or unsupported, do not fabricate a location.
A preceding excerpt ends before the current saved highlight begins, at most 320 chars, in same chapter
and edition, no forward material. If exact anchor cannot be resolved, no cue. Label describes the source
position, not that the user necessarily read or comprehended every earlier paragraph.
 
After a gap of at least two hours, only when there is an exact saved anchor and no audio mode,
a small optional "Before your return point" cue appears. Tap to show exact author prose; no popup,
streak, progress demand, or background AI. Hide cue on interaction/page change/audio/book exit.
Menu "Before this page" requests context manually. Timing is stored per immutable book ID locally.
The selection-to-AI path now also verifies exact text against the source map before sharing;
requires one unambiguous single-block selection. Adjacent text used internally for matching is never
shared. This favors safe failure over fabricated source. It also restricts native selection customization
to the installed same-signed optional AI Link. 
Important limitations: normalized extract is not byte-for-byte XHTML, CSS visibility may be more complex,
source resolver deliberately does not support all publisher layouts, and current locator's highlight
may not be provided by some WebViews. Tests use actual Readium resources and constructed locators,
not physical device selection or actual currentLocator behavior. No claim absolute spoiler-proof LLM.
Future: actual displayed/marked/audio-completed source evidence, short recap of read passages only
with source citations, local model evaluation, cross-book evidence, widgets. 
