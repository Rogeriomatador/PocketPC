# PocketPC — 0.1.0-alpha21

PocketPC is an experimental Android desktop/runtime project whose goal is to turn a
phone into a practical PC-like workspace while keeping strict evidence boundaries.
It can cooperate with Android desktop/freeform/display APIs, but it does not pretend
that Android applications are Windows processes or that unsupported runtime features
already work.

## Abrir qualquer arquivo como num PC — programas integrados

PocketPC now has PC-style file associations: a double-click in Explorer (or
Downloads) opens the file in the PocketPC program for its type, inside a normal
desktop window. Every file opens in its own window, like on a desktop OS.

| Tipo | Programa padrão | Recursos |
| --- | --- | --- |
| TXT, MD, LOG, CSV, INI, JSON, XML, código-fonte (KT, PY, JS, TS, PS1, BAT…) | **Bloco de Notas** | editar e salvar no mesmo encoding/BOM/quebra de linha, Salvar como, localizar, quebra automática, zoom de fonte, Ctrl+S / Ctrl+Shift+S / Ctrl+F / Ctrl+O, modo somente leitura para arquivos grandes ou binários |
| PNG, JPG, WebP, GIF, BMP, HEIC/HEIF, AVIF | **Fotos** | zoom por pinça/roda do mouse/botões, arrastar, girar, anterior/próxima na mesma pasta, decodificação limitada a 4096 px |
| MP4, MKV, WebM, MOV, 3GP / MP3, FLAC, OGG, OPUS, WAV, M4A | **Player de Mídia** | play/pausa, barra de busca, ±10 s, mudo, repetir, velocidade 0,5×–2× (codecs do próprio Android) |
| PDF | **Leitor de PDF** | páginas contínuas, zoom 50–400 %, navegação por página (PdfRenderer do Android) |
| ZIP, JAR | **Compactados** | navegar como pasta, abrir qualquer item no programa certo, extrair tudo para o PocketDrive com proteção contra *zip slip* e limites de tamanho |
| HTML, SVG, atalhos `.url`/`.webloc` | **Navegador** | abre em nova aba |
| EXE, MSI, MSIX, APPX | **Runtimes de PC** | inalterado: somente verificação de compatibilidade |
| APK | **Instalador do Android** | inalterado |
| DOCX, XLSX, PPTX, EPUB, 7Z, RAR e outros | **Outro aplicativo…** | entrega ao app Android instalado escolhido |

- **Abrir com…** in the Explorer details pane and in the right-click / long-press
  menu lists every program able to open the file; any file can also be opened as
  text in the Notepad or handed to an Android app.
- **+ Texto** creates a new text file in the current folder and opens it.
- The Start menu lists the new programs; opened empty they offer "Abrir arquivo…".
- Taskbar: clicking an app with several windows cycles through them; its menu lists
  each window and offers **Nova janela** for document programs.
- **Abrir no PocketPC** from other Android apps: PocketPC registers for
  `ACTION_VIEW` (content URIs) and `ACTION_SEND` (files and shared links), so a file
  opened or shared from any app shows up in the matching PocketPC program.

Formats are decoded by the phone's own Android platform codecs; PocketPC does not
bundle extra codecs. Windows `.exe` execution is still **not** implemented.

Evidence: IMPLEMENTED. The pure-Kotlin association, text codec, archive-path and
window-controller logic is covered by JVM unit tests. Android compile, lint, CI and
physical-device validation of these programs: NOT_EXECUTED.

## Alpha 21 — PocketDrive + self-update bootstrap

Alpha 21 separates PocketPC storage into logical volumes instead of treating the
user-selected Android folder as an unstructured directory.

- `C:` — PocketPC System: app-private, performance-sensitive runtime/cache/package
  state.
- `P:` — PocketDrive: the persisted Storage Access Framework tree chosen by the user.
- standard P: directories: Desktop, Documents, Downloads, Apps, Games, Projects,
  Pictures, Videos, Music and Shared;
- Explorer exposes P: shortcuts directly;
- completed browser downloads are staged through Android DownloadManager and then
  imported to `P:\Downloads` while PocketPC is active;
- the pending-import registry survives process restarts, so completed downloads can be
  resumed on the next PocketPC session;
- imports stream data instead of buffering complete files in RAM;
- PocketDrive finalization uses a temporary name and cleanup/rename step to avoid
  presenting partial files as completed;
- downloaded `.exe/.msi/.msix/.appx` files are classified as PC installers while
  Android packages remain separately classified.

Logical C:/P: separation does not claim physically separate flash chips. If P: points
to the phone's internal shared storage, both volumes may use the same physical device.

Alpha 21 does **not** yet implement Windows execution. Storing a Windows PC installer
is separate from executing it.

### In-app update bootstrap

Alpha 21 also introduces the first PocketPC Update Center:

- checks the stable update feed when PocketPC starts;
- exposes **Este PC > Atualizações**;
- downloads APK updates through Android DownloadManager;
- verifies HTTPS feed metadata, APK SHA-256, package name, versionCode, source revision
  and signing-certificate compatibility before enabling installation;
- release publication is additionally pinned to the public signing-certificate SHA-256
  observed in the physically validated Alpha 20 evidence bundle;
- routes unknown-source authorization through Android system settings when required;
- schedules reliable background checks with WorkManager;
- stages verified APKs through PackageInstaller rather than a generic file-open intent;
- requests no-user-action installation when Android permits it;
- falls back to the Android confirmation flow when the platform requires user action;
- posts an update-confirmation notification when background launch restrictions could
  otherwise hide the required Android confirmation;
- never treats a mismatched/unverified APK as an update.

The current Alpha 21 feed is intentionally `published=false`. Automatic delivery is
therefore **BLOCKED** until a correctly signed APK is hosted and the feed is activated.

A fail-closed GitHub Actions publisher is now implemented for that future steady-state
path. It only publishes when a long-lived compatible signing identity is supplied as
protected secrets; the signing private key is never stored in the repository.

The updater does not embed a signing private key. A compatible signing key must be
configured outside the repository before server-built releases can safely update an
installed PocketPC.

A fail-closed Windows bootstrap now exists at
`scripts/bootstrap-update-signing-windows.ps1`. It verifies the keystore certificate
against the physically observed Alpha 20 signer before it can configure protected GitHub
Actions Secrets.

Alpha 21 is the bootstrap version: because the installed Alpha 20 does not contain the
new updater, Alpha 21 still has to be installed once. After that transition, routine
future updates are designed to be discovered/downloaded/verified from inside PocketPC,
with only Android's own installation confirmation remaining when the platform requires
one.

## Alpha 20 — Desktop UX Overhaul

Alpha 19 established the first physically observed desktop UI on the POCO X7 5G.
Those real-device screenshots showed that the shell worked, but also exposed major UX
problems: oversized browser chrome, generic window sizing, weak file-management UX,
prototype-looking Material defaults and too much diagnostic information in user-facing
screens.

Alpha 20 is a deliberate redesign around those findings.

### Desktop shell

Implemented in source:

- sensor-landscape immersive host;
- persistent bottom taskbar with pinned/open/active application state;
- custom PocketPC Start logo, launcher and system tray;
- wallpaper-safe icon labels;
- PocketPC-specific dark/light visual system instead of default Material colors;
- movable, minimizable, maximizable and resizable internal windows;
- left/right snap with automatic refusal of unusable half-width layouts;
- per-app window contracts:
  - default width/height;
  - minimum size;
  - maximum size;
  - initial position;
  - content padding;
- position-aware resize and drag bounds;
- layout persistence using the Alpha 20 v2 geometry store;
- right-click, touch long-press, hover, pointer cursors and keyboard shortcuts.

### Browser

The integrated browser was rebuilt for landscape efficiency:

- compact tab strip;
- compact single navigation/address toolbar;
- page content consumes the remaining workspace instead of being pushed below several
  control rows;
- multiple browser tabs;
- independent WebView state/history stored per tab during the PocketPC session;
- desktop mode uses a Windows desktop Chrome-style User-Agent;
- Google/search navigation;
- back/forward/reload/home;
- Android DownloadManager integration;
- open current page externally when needed.

Desktop User-Agent mode only affects websites loaded inside the PocketPC browser. It
does not claim the device or external Android applications are Windows.

### Explorer

The file manager is now a desktop-style workspace:

- sidebar;
- breadcrumb/path toolbar;
- search;
- tabular file listing;
- type, size and modification metadata;
- selection and double-click/open;
- responsive details pane;
- create directory;
- rename;
- delete;
- persistent Storage Access Framework root.

Copy/move/paste are intentionally not exposed yet because their transactional backend
has not been implemented.

### Este PC

The former user-facing System view is now **Este PC** with four tabs:

- Visão geral;
- Hardware;
- Desktop;
- Diagnóstico.

The PC-style hardware view is backed by real Android/device data when available:

- SoC manufacturer/model;
- CPU logical core count;
- RAM total/available;
- internal storage total/free;
- screen resolution/density/refresh rate;
- battery/temperature;
- active network transport;
- Android/API/security patch;
- kernel;
- ABIs;
- OpenGL ES and Vulkan feature advertisement.

These values describe the phone hardware used by PocketPC. They are not fabricated
desktop CPU/GPU identities.

### Apps, games, downloads and controls

- installed Android application/game launcher;
- adaptive app library grid;
- real installed-app icons with fallback;
- Android CATEGORY_GAME classification;
- persistent game compatibility profiles;
- separate observed mouse/keyboard/gamepad/external-display evidence;
- internal Downloads view using DownloadManager query/status/progress/open/remove;
- compact Control Center;
- Store workspace backed by Google Play intents/web fallback, not a fake PocketPC
  marketplace;
- Displays workspace that only reports external displays Android actually exposes;
- task-manager-style Performance view for PocketPC UI/process telemetry.

Performance telemetry is explicitly scoped to PocketPC. It is not third-party game FPS
and it is not global GPU utilization.

## Evidence state

### Alpha 20

Alpha 20 completed the real Windows build + install + device chain on the POCO X7 5G.
The exact APK was hash-verified after installation and the run reached
`POCKETPC_FIRST_PHYSICAL_TEST_OK`.

The physical result established the Alpha 20 host baseline: landscape PASS, app launch
PASS, native host PASS and host filesystem PASS. Linux/rootfs link semantics remained
BLOCKED because Android denied the direct hardlink capability.

### Alpha 21 current HEAD

- DESIGN: advanced;
- IMPLEMENTED: yes;
- STATICALLY VALIDATED: ongoing source/policy audit;
- SOFTWARE TEST: NOT_EXECUTED after Alpha 21 PocketDrive/updater changes;
- INTEGRATION TEST: NOT_EXECUTED after Alpha 21 PocketDrive/updater changes;
- PHYSICAL: NOT_EXECUTED for Alpha 21;
- Linux/PRoot execution: BLOCKED by its independent runtime/artifact/link gates.

The physical host filesystem evidence remains:

- relative symlink: PASS;
- absolute symlink: PASS;
- NOFOLLOW cleanup: PASS;
- external symlink target preservation: PASS;
- host hardlink: DENIED on the current Xiaomi Android environment.

Android host filesystem readiness and future Linux/rootfs hardlink semantics remain
separate gates.

## One-command Windows validation

After the Alpha 21 source audit is complete:

```text
D:\Projetos\PocketPC\PocketPC-Test-Windows.bat
```

The command pulls the repository, runs policy/self-tests, performs the strict Android
build, installs the exact APK when build succeeds and continues through the physical
validation chain.

No PASS is claimed until that command actually proves it.
