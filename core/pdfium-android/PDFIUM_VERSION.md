# Pinned PDFium binary

- Upstream: bblanchon/pdfium-binaries, tag `chromium/8244`
- PDFium version: 162.0.8244.0 (published 2026-12-29)
- Source revision (`revinfo.json`): `2be387ab2df44893ceeafda0a692c20c48bad941`
- Variant: plain PDFium, `pdf_enable_v8=false`, `pdf_enable_xfa=false`
- Built with `default_min_sdk_version = 23` (project minSdk is 24)

Archive SHA-256 (verified against GitHub release digests before extraction):

| Archive | SHA-256 |
|---|---|
| pdfium-android-arm.tgz | a0ba14cf7fdd7281006c5fcd1f527e209b9dea22a8b0779f802798c8cb3a4172 |
| pdfium-android-arm64.tgz | 96d482a85ab289643cc9ca611ac29087f0148857928ac3642d22d00bd70d0446 |
| pdfium-android-x64.tgz | 5f7b94c4f74868dcf87242053fc7b40afc4c8bf7f3d1426ee27700902ac3360d |
| pdfium-android-x86.tgz | 662eacca8e4d00f1bfdca04c0b313ecc666adb1bd4e9323fa93a44f828178eba |

`libpdfium.so` SHA-256 and size per ABI:

| ABI | Size (bytes) | SHA-256 |
|---|---:|---|
| armeabi-v7a | 4,471,848 | 614511531596b67491c7ec4370a7aea63396d452fb6b6720599d045787fc270d |
| arm64-v8a | 6,732,416 | 99c450307e1f381c27bd5690f5aa5b7a3fcda8ba678433402a1613810a97a644 |
| x86_64 | 7,088,776 | 65e4778a3bcc829ff2f6a4f7cece8b0c7221c357d4706dba13edaf36af70f972 |
| x86 | 6,502,084 | 2be4f789087da88e886485e070af68634102768a2eae901a61670b0131986f8d |

ELF `LOAD` alignment (readelf): arm64-v8a and x86_64 are `0x4000`
(16KB) ✅; 32-bit ABIs are `0x1000` (16KB requirement applies to 64-bit).

Licenses: `licenses/LICENSE-bblanchon.txt` (MIT) plus the full upstream
`licenses/` directory (PDFium BSD-3-Clause + Apache-2.0 and embedded
components). There is no standalone NOTICE file upstream; the whole
`licenses/` directory must ship in the app's third-party notices.

Upgrade procedure: pin a new tag, verify archive SHA-256 against GitHub
digests before extraction, replace `.so` files, header and licenses
together, re-check 16KB alignment, and rerun the spike test corpus.
Never track `latest`.
