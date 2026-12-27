# Picking a book back up: branch `claude/return-0.66`

Built on `review-fixes-0.65` (`8989ce1`). Nothing here has run on a phone yet, and the on-device model
(Gemini Nano) has never been called with these prompts. The app version is unchanged; set it when this
branch and the bug fixes are merged.

## What changes for the reader

- **Reopening lands on the page you left.** 0.65 saves the first visible *paragraph*, which often began on
  the page before. In Chromium with Readium's own page scripts, 26 of 48 sampled pages (Austen, Conan Doyle,
  Cervantes) reopened one page early. Saving the first visible *phrase* reopened all 48 correctly.
- **A welcome-back card** after two hours away: the author's last lines and how long to a good stopping
  point, with "Read on" and "Listen". It sits over the foot of the page, never moves the text, and closes on the
  first page turn. After 20 hours or more it can also show a two- or three-sentence recap.
- **Recaps are off until the reader turns them on.** The card offers it on at most three returns; after that
  it is under Story so far. Notes are written in small steps while the book is open, because Android may refuse
  model work in the background.
- **A good place to stop.** One small button per sitting, at a chapter end, scene break or quiet paragraph end
  about five minutes in at the reader's own pace. No streaks or goals.
- **Who's this?** in the text-selection menu: where a name first appeared and its latest mentions, only from
  before the current page. If recaps are on, one generated line is added.
- **Story so far** in the menu: the notes behind the recap. This is also the easiest way to judge their quality.
- **"Your next lines" widget**, a second, separate widget. Placing it is the choice to show book text on the home
  screen; removing it erases the text. The plain widget still shows nothing about any book.
- Explain and recaps no longer disappear after each restart (0.65 forgot that the model was ready).
- Fewer menu items: Related marks, Earlier remembered context, Reflect, and the ChatGPT item when its bridge
  is not installed. Narration memory appears only if it is already on, so it can be turned off. No code or data removed.

## Rules the code keeps

- The model only receives text from before the current page, and only text that was read. Jumps and skimming do not count.
- Going back in a book never shows a note or recap made further on.
- Output is refused if it has a name the source text does not contain, the wrong language, links or
  formatting, or a cut-off ending. This catches obvious faults; it does not prove a recap is right, so it is labelled.
- If the model is busy, over its quota or missing, everything except the recap still works.
- Notes and recaps stay in private no-backup storage. No network permission was added.

## Where it is

`StoryText.kt` (finding places, last/next lines, stopping points), `StoryPrompts.kt` (prompts and output checks),
`StoryNotes.kt` (storage), `StoryCompanion.kt` (what to prepare and when), `ReturnPage.kt` (card and dialogs),
`NextLinesWidget.kt`. Changes to existing files are small: `MainActivity.kt`, `NanoReadingLink.kt`, `BookmarkPlace.kt`,
one line in `FixtureStore.kt`.

## Tests

260 app tests: 256 pass, including 24 new ones. The 4 failures are the WordNet dictionary tests, whose data file is not in Git;
they fail the same way on 0.65 in this checkout.

`BookAdoptionRuntimeTest` sometimes hangs after `AppearanceRuntimeTest` in the same process. Untouched 0.65 does
the same, so each class was run in its own process.

## To check on the phone

1. Leave a book mid-paragraph, close the app fully, reopen: same page, same first words. Also try scroll mode.
2. Come back after two hours: is the card welcome or in the way?
3. Turn on recaps and read for about 15 minutes, once in English and once in Spanish. Are the notes in Story so far true? Google does not
   say whether Nano supports Spanish well.
4. Watch battery use, and check that narration does not stutter while notes are being prepared.
5. Bookmarks: old ones still show as marked on their page; new ones reopen exactly.
