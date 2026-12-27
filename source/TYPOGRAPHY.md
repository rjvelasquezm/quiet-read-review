# Quiet Read typography and low-chrome integrated lab 0.4

This is a compiled original-fixture Android lab, not a production release or actual Pixel screenshot.
Existing Quiet Read 0.2.0 on the user's phone is untouched. The background service and shared
locator/bookmarks from 0.3 are retained. The exact EPUB source remains unchanged.

## Deliberate design
- One compact 48dp header: book title, direct reading-mode switch, Aa appearance and menu.
  No permanent progress dashboard, large mode cards or status banners while reading.
  Bottom media controls appear ONLY in audio modes, with a separately visible Follow button
  only after the reader deliberately detaches. Mode changes between audio and immersive
  do not restart the service. Popup menu contains bookmarks and all three explicit modes.
- Native root handles safe system bars/display cutout and consumes their insets; Readium
  fragment configured not to pad them twice. Compact controls have 48dp minimum target;
  true safe areas, large-font behavior and header reflow require physical testing.
- Bundled OFFLINE family choices: Literata variable regular/italic and Atkinson Hyperlegible
  Next regular/italic (same original OFL font binaries as previous user reader), and EB
  Garamond regular/italic (official Google Fonts source, SIL OFL 1.1). Includes 3 licenses.
  Default Literata, publisher layout preserved; explicit publisher-face choice and explicit
  custom layout with left alignment, 1.65 leading and disabled hyphens. Type changes issue
  semantic locator restoration; transient reflow does not update the stored audible anchor.
- Verified actual font axes (by fontTools): Literata opsz 7–72, wght 200–900; EB Garamond
  wght 400–800; Atkinson Next wght 200–800. Observed x-height at nominal weight400,
  Literata opsz18=0.508em, EB Garamond=0.405em, Atkinson=0.496em; calibrate the font ratio
  to similar lowercase visual size as a starting point for fair subjective comparison.
  This is not evidence one font improves comprehension; test real reading with actual rendered
  pixel-size and line lengths. Size range relative 90–220%, calibrated fontScale cap 240%.
  Platform font scale used for initial choice, user choices stay in local preference storage.
- Three themes warm paper/minimal muted ink, white, night (true black); use actual Readium
  theme colors. 24 additional host preference, contrast and size calibration assertions pass.
  Body and muted ink against paper/white/night >= target 7 and 4.5 WCAG contrast, respectively.
  Actual text/highlight render and physical grayscale readability unverified. Full source author
  graphics and structure are not silently replaced.
- Quiet design study PNG is a manually drawn visual sketch from the three mode states and
  original fixture; NOT output from the APK or a Pixel screenshot. It uses actual font
  binaries and palette, approximates page layout and preserves the original chart's form
  for illustration. Actual EPUB rendering, pagination, emphasis, equations, links, font face,
  system insets and note display all still require real-device verification. The app does not
  automatically redraw charts in imported books.

Sources and licensing:
https://readium.org/kotlin-toolkit/3.4.0/guides/navigator/epub-fonts/
https://readium.org/kotlin-toolkit/3.4.0/guides/navigator/preferences/
(note docs call setFontWeightRange but 3.4.0 tagged code method is setFontWeight(ClosedRange<Int>)).
Literata/Atkinson Next from original user Quiet Read 0.2.0 source and licenses; axes and
SHA256 in FONT-SHA256.txt. EB Garamond official source:
https://raw.githubusercontent.com/google/fonts/main/ofl/ebgaramond/EBGaramond%5Bwght%5D.ttf
https://raw.githubusercontent.com/google/fonts/main/ofl/ebgaramond/EBGaramond-Italic%5Bwght%5D.ttf
https://raw.githubusercontent.com/google/fonts/main/ofl/ebgaramond/OFL.txt
Original byte-for-byte unmodified fonts included under OFL, full license files bundled.
No commercial ETBembo or Gill Sans copied. See TUFTE-DESIGN.md for source ideas and hypotheses.

## Still to do
Actual file import/library and per-book journal, W3C fidelity corpus visual acceptance,
book revision migration/rollback (do not replace user data), measured physical 30-minute
screen-off playback interruption/focus battery test, long book pacing and exact return,
optional source-grounded read-reentry/notes and research shelf; test design against same
engine/edition/anchor. Nothing was installed on user phone. No production readiness claim.
