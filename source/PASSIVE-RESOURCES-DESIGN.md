# Offline EPUB admission hardening — candidate 0.12
A static source audit reproduced three admission-policy omissions in the existing lab:
undeclared automatic remote image, local-file CSS reference, and file-scheme srcset.
All three synthetic input archives were admitted by the old validator. This test
did not open a renderer, access any file mentioned by the synthetic URLs, make a network
request or demonstrate a WebView exploit. The reader's lack of INTERNET permission
remains an independent protection. The existing 0.10 beta is for the bundled sample
or trusted EPUBs only, not a sandbox claim.

The candidate checks automatic resource references in manifest items, XHTML/SVG,
NCX/SMIL, inline CSS, style elements, declared or extension-based stylesheets and
nested local stylesheet imports. It rejects out-of-container paths, the file/content
schemes, remote automatic resources, active embedded HTML/SVG, event handlers,
link ping, autoplay, base-URL rewriting, XML stylesheet PIs, and active SVG animation
elements. External authored ordinary web/mail/tel hyperlinks remain inert references
handled by the reader's existing stay-in-reader confirmation; they are not fetched.
Local images, book styling, fonts, static SVG, common raster/font data URLs and
normal MathML are preserved. CSS lexical checks account for quoted strings, escaped
identifiers, escaped URL components, comments, @namespace metadata and imports.
Unrecognized resource functions and unsupported stylesheets fail conservatively;
this is not a comprehensive CSS, EPUB or browser sandbox validator.

Legacy standard XHTML/SVG/DAISY NCX DTD identifiers are recognized narrowly, while
external entity resolution stays blocked. The exact publisher Ifigenia NCX
compatibility issue from the first stricter pass was corrected with a narrow
DAISY identifier check, not by disabling the gate. Both previous actual English
and Spanish publisher fixtures still pass and remain byte-for-byte unchanged.

Each import writes a private atomic admission receipt with only policy version
and the immutable publication's hash. Every open checks the actual file SHA-256
as before. Older/missing/invalid receipt means revalidate before rendering; a
rejected older book stays in storage untouched. Only verified bytes are stamped.
The cache avoids repeated decompression after a valid receipt, not a guarantee
of fast device cold start. No book content, user notes or credentials leave the device.

Pinned Readium navigator 3.4.0 source review: reflowable and fixed layout
page fragments enable JavaScript for internal reader functionality; they
add the Readium Android interface and intercept virtual publication requests.
WebViewServer serves app asset paths through an allowlisted WebViewAssetLoader
and publication content through its resource container; the examined setup
methods do not explicitly configure file/content access flags. Quiet Read only
adds the bundled fonts glob, not all assets. Application INTERNET permission is
absent; external link listener suppresses automatic external navigation.
Actual WebView origin, file/content access defaults and injected page behaviour
still require a real Android runtime/physical acceptance. Do not disable
JavaScript blindly because readers need it for navigation, selection and sync.
Do not describe this admission gate as proven isolation against arbitrary active books.

Primary references:
- https://www.w3.org/TR/epub-33/ (remote resources, file URLs, data URL restrictions)
- https://developer.android.com/privacy-and-security/risks/webview-unsafe-file-inclusion
- Pinned official Readium 3.4.0 Maven source artifact:
  https://repo.maven.apache.org/maven2/org/readium/kotlin-toolkit/readium-navigator/3.4.0/readium-navigator-3.4.0-sources.jar
  R2EpubPageFragment.kt 171–182; R2FXLPageFragment.kt 152–168;
  WebViewServer.kt 105–133, 161–195, 269–279.

Android WebSettings official reference states file access defaults off for
target R+ but still allows the special APK asset/resource URLs; content URL
access defaults on. Quiet Read's target 37 and manifest are not a substitute
for directly observing actual settings. A supported before-load WebView settings
hook was not found in the exact Readium Configuration class. A post-load traversal
would be too late to claim early isolation, so do not add one merely to claim
security. Consider upstream-supported pre-load configuration or a reviewed
dependency patch only if the physical acceptance establishes a concrete need.
https://developer.android.com/reference/android/webkit/WebSettings#setAllowContentAccess(boolean)
https://developer.android.com/reference/android/webkit/WebSettings#setAllowFileAccess(boolean)

Host timing only, five alternating full validation and receipt+hash checks with
warm host filesystem cache: Reminiscences (380,039 bytes) median full 108 ms
(range 75–180), receipt+hash 1 ms (1–1); Ifigenia (2,502,236 bytes) median full
92 ms (76–121), receipt+hash 3 ms (2–3). These are noisy shared cloud host
measurements, not Android or cold-start performance; they support avoiding
unnecessary revalidation after an immutable receipt. Every future semantic
change to resource admission must bump POLICY so an old receipt cannot bypass
the updated rule.
