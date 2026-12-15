# Lot S5 : tout en SDL, plus de LWJGL

Date : 2026-12-13. Document de conception, à relire **avant tout code**. Décision de l'utilisatrice du même jour : **tout passe dans
la fenêtre SDL3 de gale** (le jeu, les éditeurs eMapFactory et eMapFactoryZeroK, chaque outil et exemple qui appelle `Gale.run`) et la
**fenêtre AWT est supprimée**, avec `lwjgl3-awt` et `lwjgl-jawt` ; puis OpenGL est appelé **par FFM** au lieu de LWJGL : plus aucun
LWJGL, gale ne dépend plus que de Java et de SDL3 (plus `libGL` / `libvulkan` du système). OpenGL reste un backend de rendu (le repli
de Vulkan, dans la fenêtre SDL). `java.awt` pour les images (`BufferedImage`, `ImageIO`, sans écran) n'est pas une fenêtre et reste.

Ce qui n'est pas rediscuté : SDL3 par FFM (D6, D7, `RENDER_BACKENDS.md` §4), les entrées de S1 (`SDL_S1.md`), le choix et le repli des
backends (`RUNTIME.md`, « Choice and fallback »), R6bis (Vulkan par défaut, gale `f0dd1f3`). Ce texte lève D1 (« AWT gardé pour les
éditeurs s'ils mêlent des composants Swing ») : vérifié, aucun module n'en a (§1.6). Les chemins `Fichier.java:ligne` renvoient à
`develop` au 2026-12-13 : gale `f0dd1f3`, ewol `a72f44c`, ege `c4db0e9`, dementia `51e3dbe8`, eMapFactory `c6c21f7`, eMapFactoryZeroK
`0216efc`, eMapRender `2f4a435` (les commits de R6bis dans dementia et les éditeurs n'étaient pas encore poussés). Lus sur le poste :
SDL3 3.4.20, Mesa 26.3.1, libglvnd 1.7.0 (`/usr/include/GL/glcorearb.h`), LWJGL 3.3.3, lwjgl3-awt 0.1.8.

## 0. En bref

- **Deux moitiés, dans cet ordre.** **S5-A, la fenêtre** : parité de la fenêtre SDL, filets sous SDL, bascule du défaut d'OpenGL,
  suppression d'AWT. **S5-B, OpenGL en FFM** : liaisons générées comme celles de Vulkan, `gale-gl` sans LWJGL. Le générateur (S5.7)
  avance en parallèle de A ; la migration de `gale-gl` (S5.8) vient après la suppression d'AWT, pour n'avoir qu'un chemin de contexte
  (`GlContextSurface`).
- **Ce qu'AWT donne et que SDL n'a pas encore** (§1.2) : les formes du curseur (ewol en demande 23 des 30 valeurs de `Cursor`), le
  dépôt de fichiers et de texte d'un autre programme (`FileUpload` d'ewol), la pipette d'écran (les deux éditeurs l'offrent par
  `ColorPickerDialog` ; **sous SDL elle est absente même quand le portail existe** : `SdlWindow` ne surcharge pas
  `canPickScreenColor`), la liste des écrans (aucun appelant hors de gale), l'économiseur d'écran laissé libre (SDL le bloque par
  défaut), la fenêtre centrée à l'ouverture. Le presse-papiers système **n'existait dans aucune fenêtre** (`ClipBoard` était un bouchon,
  ewol copiait dans son processus) : décidé : texte par SDL (Q-S5-2, §2.4), fait en S5.1.
- **Deux pertes sans remède propre** : pendant un glisser, SDL ne dit pas le genre (fichiers ou texte) et ne transmet pas le refus de
  l'application ; la pipette sans portail (X11 sans portail, Windows, macOS) n'a plus de chemin (Q-S5-1 : décidé, le portail seul).
- **Filets** : dementia (9 scènes) et les éditeurs (16 et 18) ont déjà joué sous SDL + GL à 0 px contre les références d'AWT (S1.7,
  R4.6i) ; **ewol (24) et ege (6) jamais** (`RENDER_R4_EWOL.md:1065`) : S5.0 les joue avant tout code. Aucun réenregistrement prévu ;
  s'il en fallait un, il attend l'accord de l'utilisatrice.
- **OpenGL par FFM** : `render.gl` appelle **120 fonctions C distinctes** (+ 7 dans ses tests) et lit **176 constantes** ; LWJGL y
  sert aussi `GLCapabilities` (4.5, 4.6, trois extensions), `MemoryStack` (un endroit), le chargement explicite (`GlContextLoader`) et
  l'intervalle d'échange d'AWT (`GlSwapInterval`). Un générateur sur le modèle de `VkBindgen` lit `glcorearb.h` (Q-S5-5, décidé), vérifie chaque
  constante et chaque prototype par `cc`, écrit `render.gl.ffi` (committé, test de fraîcheur) ; les fonctions viennent de
  `SDL_GL_GetProcAddress`, une table par appareil.
- **Sans écran** : sonde de ce jour (§8) : le pilote `offscreen` de SDL fait un contexte **OpenGL 4.6 de compatibilité sur llvmpipe,
  par EGL, sans serveur X**. Les filets restent sous Xvfb + pilote `x11` (références faites par GLX, `xdotool` nécessaire) ; les
  contrôles de gale peuvent passer sur `offscreen` s'ils y donnent 0 px (S5.2).
- **Sous-lots** S5.0 à S5.11 (§5) ; **questions** Q-S5-1 à Q-S5-5, toutes décidées le 2026-12-13 (§7).

## 1. Inventaire

### 1.1 Le paquet de la fenêtre AWT

`gale/src/main/org/atriasoft/gale/window/awt/` : **14 fichiers, 2 467 lignes** ; dans `gale-gl`, 3 fichiers (284 lignes) et un fichier
de services ; tests : 8 fichiers (871 lignes) dans `gale/src/test/.../window/awt/`, plus `GlSwapIntervalTest` (29).

| Classe (lignes) | Rôle | Sous SDL aujourd'hui | En S5 |
|---|---|---|---|
| `AwtWindow` (925) | `JFrame`, boucle sur l'EDT, entrées, `Robot` de la capture ; fin par `System.exit` (`shutdownAndExit`, `AwtWindow.java:827-833`), `Gale.run` rend 0 aussitôt | `SdlWindow` (983) : boucle sur le fil de `Gale.run`, qui rend le code | supprimée (S5.6) |
| `TypedCharacters` (210), `KeyRepeats` (142), `GrabbedMotion` (114) | caractère de la disposition, paires de répétition X11, règles de la capture | `SdlInput`, `SdlKeys`, `KeyLayout`, `MouseFocus` (S1) : même contrat, tenu par `SdlInputTest` (57 cas) | supprimées |
| `AwtCursors` (209), `AwtNativeCursors` (83) | les 30 valeurs de `Cursor` : un curseur prédéfini d'AWT, ou une forme dessinée en Java2D sans écran (mains, doubles flèches, interdit, transparent) | **rien** (`WindowBackend.setCursor` par défaut) | curseurs système de SDL, deux dessinés (§2.1) |
| `AwtDropTarget` (168), avec `window.UriList` (42) | dépôt d'un autre programme : liste Java de fichiers, `text/uri-list`, texte ; genre connu pendant le glisser ; pointeur « copie » ou « refus » selon `acceptDrop` | **rien** | `SDL_EVENT_DROP_*` (§2.2), avec deux pertes |
| `AwtScreenPicker` (256) | pipette par `Robot` : capture des écrans, une `JWindow` par écran, loupe ; second de `ChainedScreenPicker`, après le portail | **rien** : `canPickScreenColor` faux | le portail seul (§2.3, Q-S5-1) |
| `AwtFullScreen` (94) | `GraphicsDevice.setFullScreenWindow` | `SDL_SetWindowFullscreen` sans mode (S4.7) | supprimée |
| `AwtIdentity` (97) | `WM_CLASS` par réflexion (`--add-opens java.desktop/sun.awt.X11`), icônes | `SDL_HINT_APP_ID` (`SdlWindow.java:246-252`), `SDL_SetWindowIcon` (`:749-761`) | supprimée ; l'`--add-opens` des scripts de dementia (`play.sh`, `smoke.sh`, `reference-images.sh`, `scene-bench.sh`, `dist/launcher-test.sh`) devient inutile |
| `AwtPacing` (66) | budget de la boucle, fréquence de l'écran lue une fois par écran | `SdlLoop` (même budget, plancher D9, `FrameLimit`) | supprimée |
| `AwtSurface` (31), `AwtSurfaceFactory` (41), `AwtWindowProvider` (31) | le canevas vient du backend par `ServiceLoader` | `GlContextSurface`, `VulkanSurface` | supprimées, avec `gale-gl/src/resources/META-INF/services/org.atriasoft.gale.window.awt.AwtSurfaceFactory` et la ligne `awt` de celui de `WindowBackendProvider` |
| `gale-gl` : `GlAwtSurface` (124), `GlAwtSurfaceFactory` (19), `GlSwapInterval` (141) | `AWTGLCanvas` à 4 échantillons ; intervalle par `GLX_EXT/MESA/SGI_swap_control`, WGL, CGL (LWJGL) | `GlPresenter` (`SDL_GL_SetSwapInterval`) | supprimées (S5.6) |

### 1.2 Ce que les appelants demandent à la fenêtre

| Fonction | AWT | SDL aujourd'hui | Appelants |
|---|---|---|---|
| Clavier, souris, molette, capture, saisie de texte, focus, plein écran, cadence | oui | oui, même contrat (S1, S4.7, `b3a35a2`) | tous |
| Formes du curseur | `AwtCursors` | aucune | ewol : **23 valeurs** distinctes dans 9 fichiers (`Widget`, `context/InputManager`, `DragManager`, `SplitPane`, `Resizable`, `FloatingPanel`, `TreeView`, `media/ImageCropper` (6), `theme/CursorNames` qui les nomme pour les thèmes) ; les éditeurs et le jeu à travers ewol ; le guide `Cursors`, la page `ShowcaseCursorsPage` |
| Dépôt d'un autre programme | `AwtDropTarget` | aucun | ewol : `EwolContext.onExternalDrag` (`EwolContext.java:604-615`) → `DragManager.onExternal` (`DragManager.java:379`) → les cibles de genre `files` ou `text` : `FileUpload`, les guides `DragAndDrop` et `Uploads`, `ShowcaseDragDropPage`. Ni les éditeurs ni le jeu |
| Pipette d'écran | portail, puis `Robot` | aucune, **même avec un portail** | ewol `ColorPickerDialog` (œil allumé par défaut, `:146` ; caché quand `ScreenPick.isSupported()` est faux, `:552`) ; chaque éditeur, par le widget `ColorPicker` qui ouvre ce dialogue : `tools/ToolLight`, `tools/ToolFog`, `texture/TileConfig`, `texture/PathLayer`, `dialog/RenderSettingsDialog` |
| Presse-papiers système | **non** (état avant S5.1) : `ClipBoard.set` / `request` ne faisaient rien, `get` rendait `null` ; `GaleContext.clipBoardGet` renvoie l'événement sans donnée (`:205`) | non | ewol : `internal/AppClipboard` (avant S5.1, une copie gardée dans le processus ; depuis, elle s'appuie sur `ClipBoard`), `TextEditing`, `TextField` (sélection primaire au bouton du milieu, `:711-743`), `CodeBlock` |
| Écrans | liste d'AWT, centrer (`centerOnMonitor`, `AwtWindow.java:375`), indice à l'ouverture et au déplacement (`computeMonitorIndex`, `:394`) | liste vide (`SdlWindow.java:941`), `setMonitor` journalisé (`:789`), `placed(…, -1)` (`:301`) | **aucun hors de gale** (`getMonitors`, `setMonitor`, `setMonitorIndex`, `onMonitorChange` : 0 dans ewol, ege, dementia, les éditeurs) |
| Position à l'ouverture | centrée (`setLocationRelativeTo(null)`) ; la position est celle du cadre | celle du gestionnaire de fenêtres ; la position est celle de la surface | aucune application n'enregistre de position |
| Densité | `describe` lit l'échelle de l'écran | `SDL_GetWindowPixelDensity` lue, sans `SDL_WINDOW_HIGH_PIXEL_DENSITY` (`SDL_S1.md` §2.8) | ewol en pixels de l'écran, le logique par `Widget.px` (`Widget.java:516`) |
| Économiseur d'écran | laissé libre | **bloqué** : défaut de SDL (`SDL_HINT_VIDEO_ALLOW_SCREENSAVER` = 0, `SDL_hints.h:3704-3716`) ; les scripts posent 1 | le jeu (voulu) ; les éditeurs (pas voulu) |
| Fin | `System.exit` sur l'EDT | `Gale.run` rend le code ; la JVM s'arrête quand ses fils s'arrêtent | les `main` des éditeurs ignorent le code (`EMapFactory.java:25`), ceux d'ewol et d'ege aussi |
| Touches de focus | `deliverFocusTraversalKeys` (Tab rendu à gale) | sans objet | dementia `releaseFocusTraversalKeys` (`Dementia.java:128`, `:159`) : code mort après S5 |
| `openURL` | non (journalisé, `GaleContext.java:582`) | non | aucun |
| Boîtes de fichiers | aucune : `JFileChooser` nulle part, ewol a son sélecteur (`widget/meta/filechooser`) | — | — |

### 1.3 Les lanceurs et la fenêtre qu'ils prennent

| Dépôt | Lanceurs | Fenêtre depuis R6bis |
|---|---|---|
| gale | 10 en sources de test : `GaleRunTest`, `HeadlessApiCheckTest`, `PlatformLoopTest`, `ApiCheckRun`, `SdlInputRun`, `SdlPaceRun`, `VkClearRun`, `VkSwapchainRun`, `VkFallbackRun`, `VkWindowDemo` ; `GlDeviceSmoke` et `RenderApiCheck` font **leur propre `JFrame` + `AWTGLCanvas`** sans `Gale.run` | headless ou sdl ; ces deux-là AWT |
| ewol | `Ewol.run` (`Ewol.java:200`) ; 7 exemples (`samples/`, dont `Showcase` et `site/SiteCapture`, la galerie) ; 44 guides (`src/test/guide`) ; `UiReferenceApplication`, `UiShapesRun`, `ImageRender`, `AuthorRender` | rien de demandé : Vulkan + SDL sur un vrai GPU, **GL + AWT sous Xvfb** (lavapipe seul n'est jamais pris par défaut) |
| ege | `LabApplication` (le labo ; aussi par `dementia --lab=weapon` et les `tools/lab.sh` d'eFlora, eArchi, eFauna), 7 exemples, `SceneCheckRun`, `SceneCheckWidgetRun`, `ViewShapesCheckRun` | idem |
| dementia | `Dementia` (préférence `sdl`, `--window=awt|sdl` épingle : `LaunchWindow.java:30`, `:95`) ; `SceneBenchRun` (headless) | sdl ; AWT par `--window=awt`, ou quand SDL3 manque |
| eMapFactory, eMapFactoryZeroK | `EMapFactory` (+ `EditorReferenceApplication`) ; R6bis pose `gale.backend=gl` avant `Ewol.run` | **GL + AWT**, partout |

Après R6bis, AWT ne sert donc plus qu'**aux éditeurs**, à toute application non épinglée sur une machine sans Vulkan matériel (les
contrôles sous Xvfb, une machine virtuelle), au repli du jeu sans SDL3, et aux scripts qui l'épinglent.

### 1.4 Les scripts et les filets

| Script | Fenêtre | Filet, et ce qui a déjà joué sous SDL |
|---|---|---|
| dementia `tools/reference-images.sh` | `REF_WINDOW=awt` par défaut, épinglé (`:672-676`) ; `sdl` : `-Dgale.window=sdl -Dgale.backend=gl -Dgale.gl.samples=1` (`:687`) | 9 scènes, 0 px ; **9 / 9 à 0 px sous SDL** (S1.7) |
| dementia `smoke.sh` (`SMOKE_WINDOW=awt` épingle), `k1smoke.sh` (`awt` par défaut, `:50`), `smoke-inputs.sh both` (AWT contre SDL) | AWT épinglé | état par l'API de débogage ; vues K1 à l'œil |
| eMF, ZK `tools/editor-reference.sh` | défaut de GL ; `--window sdl` (R4.6i, `:659`, gare le pointeur par `xdotool`) | 16 et 18 scènes ; **16 / 16 et 18 / 18 à 0 px sous SDL** (`RENDER_R4_EDITORS.md:1518`) |
| ewol `tools/ui-reference.sh` | défaut | **24 scènes, jamais sous SDL** |
| ege `tools/scene-check.sh` | défaut | **6 scènes et le contrôle de `widgetoff`, jamais sous SDL** |
| gale `tools/render-api-check.sh` | `WINDOW=awt` par défaut (`:28`) ; la grille par le canevas AWT de `RenderApiCheck` | grille et mode API au pixel ; `--window sdl` passe |
| gale `tools/gl-device-check.sh` | `GlDeviceSmoke` (`JFrame`) | 31 PASS |
| ewol `site-capture.sh` (galerie), `author-render.sh`, `ui-shapes-check.sh` (partie GL) ; ege `lab-smoke.sh`, `view-shapes-check.sh` (GL) ; `tools/lab-smoke.sh` d'eFlora, eArchi, eFauna | défaut | sans référence : deux passages égaux, des pixels connus (`AuthorRender`), une sortie à 0 |
| Vulkan : `ui-reference-vulkan.sh`, `--backend vulkan` des autres, `smoke-vulkan.sh`, `scene-bench.sh` | headless | pas touchés par S5 |

Ce qui change un pixel sous SDL et que les scripts doivent tenir (tout est déjà dans `editor-reference.sh` et `reference-images.sh`) :
Xvfb donne **4 échantillons à SDL** et 1 au canevas d'AWT (`-Dgale.gl.samples=1`) ; le **pointeur de X au-dessus de la fenêtre**, que
SDL rapporte (entrée, mouvement) et que le canevas d'AWT n'entendait pas (le garer hors de la fenêtre) ; l'environnement de SDL
(`SDL_VIDEO_DRIVER=x11`, `SDL_VIDEO_ALLOW_SCREENSAVER=1`, `__GLX_VENDOR_LIBRARY_NAME=mesa`, `__EGL_VENDOR_LIBRARY_FILENAMES` vers
`50_mesa.json`, le bac à sable D-Bus et méthodes de saisie de S1.5). L'alpha (aucun bit) est déjà celui d'AWT (S1.4, fait 2).

### 1.5 Les tests qui tiennent à AWT

- gale : les 8 tests de `window/awt/` (`TypedCharactersTest`, `KeyRepeatsTest`, `GrabbedMotionTest`, `FocusTraversalKeysTest`,
  `AwtPacingTest`, `AwtIdentityTest`, `AwtFullScreenTest`, `AwtCursorsTest` dont le dessin des formes est gardé, §2.1) ;
  `GlSwapIntervalTest` ; `GlContextLoaderTest` (9, l'état global de LWJGL : S5.8) ; les cas AWT de `BackendsTest` (AWT défaut de GL,
  `vulkan` + `awt` refusé, chaîne finissant par `gl` + `awt`) et de `WindowContextFallbackTest` (repli de S1.7 et de R6bis vers `awt`) ;
  `ModuleBoundary.LWJGL` nomme `org.lwjgl.system.jawt.JAWT` et `org.lwjgl.opengl.awt.AWTGLCanvas`, `GaleGlBoundaryTest` exige LWJGL.
- dementia : `LaunchWindowTest` (9), `CrashReportTest` (le conseil `--window=awt`), `DementiaTest` (`releaseFocusTraversalKeys`),
  `OptionHelpTest`.
- Aucun test d'ewol, d'ege ni des éditeurs n'ouvre de fenêtre (`ApplicationStartTest` n'en ouvre pas).

### 1.6 Hors de gale, rien ne tient à AWT

`javax.swing` : 0 import hors de gale. `java.awt` hors de gale (ewol, ege, dementia, les éditeurs, eMapRender ; sources et tests,
imports) : `image.BufferedImage` (90), `Graphics` / `Graphics2D` (14), `Rectangle` (9), `RenderingHints` (7), `Color` (7),
`image.DataBufferUShort` (5), `GradientPaint`, `Polygon`, `BasicStroke`, `Shape`, `Dimension`, `geom.*`, `Font` / `FontMetrics`
(dementia `tools/procgen/PlacePreview`) : des images. Les exceptions sont dans dementia : `KeyboardFocusManager` (`Dementia.java:3`,
mort après S5, avec `Canvas`, `AWTKeyStroke` et `event.KeyEvent` de `DementiaTest`) et `java.awt.im.InputContext`
(`KeyboardLayoutDetector.java:403`, rend `null` sans écran, rattrapé). Les `FacadeBanTest` d'aval bannissent
déjà `AWTGLCanvas`. La condition de D1 est fausse : les éditeurs peuvent quitter AWT.

### 1.7 LWJGL dans `gale-gl`

- **19 fichiers principaux et 6 de test** importent `org.lwjgl`.
- **Fonctions** : **120 fonctions C distinctes** dans le code principal, une fois les commodités de LWJGL ramenées à leur nom C
  (`glGetInteger` → `glGetIntegerv`, `glGetProgrami` → `glGetProgramiv`, les `ngl*` à pointeur brut → leur nom), toutes du cœur
  d'OpenGL ≤ 4.6 ; **7 de plus dans les tests** (`glClear`, `glClearColor`, `glGetNamedBufferSubData`, `glGetUniformfv`,
  `glGetVertexArrayIndexed64iv`, `glIsEnabled`, `glIsVertexArray`). Les plus gros appelants : `GlDevice` (83 références), `GlFormats`
  (59), `GlWriter` (53), `GlProgram` (31).
- **Constantes** : **176 noms distincts** (59 dans les tests), lus dans `GL11` … `GL46C` (les classes de compatibilité ne servent que
  pour des constantes).
- **Pointeurs bruts** : 7 fonctions `ngl*` (13 appels : `nglReadPixels`, `nglGetTextureSubImage`, `nglMapNamedBufferRange`,
  `nglNamedBufferStorage`, `nglNamedBufferSubData`, `nglTextureSubImage2D` / `3D`), déjà nourries par `MemorySegment.address()`.
- **Tableaux Java** : `glProgramUniform*fv` / `iv` / `uiv` avec des `float[]` / `int[]` (`GlProgram.java:47-61` : constantes de poussée
  et bloc `Draw`).
- **Capacités** : `GL.getCapabilities()` : `OpenGL45` (le refus, `GlDevice.java:179`), `OpenGL46`, `GL_ARB_texture_filter_anisotropic`,
  `GL_EXT_texture_filter_anisotropic` (`:188-189`), `GL_ARB_polygon_offset_clamp` (`:239`).
- **Mécanique** : `GlContextLoader` (201 lignes : `Configuration.OPENGL_EXPLICIT_INIT`, `GL.create(FunctionProvider)`,
  `createCapabilities`, l'état global rendu à la fermeture, `SDL_S1.md` §7 S1.4), `MemoryStack` une fois (`GlProgram.java:258`),
  `MemoryUtil.memASCII` une fois, `BufferUtils` dans `GlDeviceSmoke`.
- **AWT seul** : `GlAwtSurface` (`AWTGLCanvas`, `GLData`), `GlSwapInterval` (`GLX*`, `WGL*`, `CGL`, `JNI.invokeI` pour
  `glXSwapIntervalMESA`, `Platform`).
- **Débogage** : aucun rappel de débogage. `gale.debug` vide et lit `glGetError` autour des créations, pose `glObjectLabel` et
  `glPushDebugGroup` (`GlDevice.java:374-398`, `GlFrame.java:298`).
- **pom** : `gale-gl/pom.xml:157-186` (`lwjgl`, `lwjgl-jawt`, `lwjgl-opengl`, leurs `natives-linux`, `lwjgl3-awt`), versions `:14-16`.
- **En aval** : dementia livre `liblwjgl.so` et `liblwjgl_opengl.so` (`tools/package.sh:151-161`), passe `-Dorg.lwjgl.librarypath`,
  garde `jdk.unsupported` pour LWJGL (`tools/dist/modules.txt`), cite ses licences (`tools/dist/licenses.txt:40-41`,
  `licenses-native.txt:3-4`) ; `PACKAGING_S4.md` interdit `-Djava.awt.headless` au lanceur (« tuerait la fenêtre AWT de repli »).

### 1.8 Ce que R6bis a posé et ce que S5 en change

R6bis (gale `f0dd1f3`) : Vulkan (200) d'abord, `gl` (100) en repli ; jamais un périphérique logiciel par défaut ; `awt` épinglé ou
préféré fait prendre `gl` ; `vulkan` + `awt` refusé ; une fenêtre `sdl` préférée qui échoue à l'ouverture donne `gl` + `awt`
(`Backends.Selection.fallbackBackend`) ; les éditeurs posent `gale.backend=gl` avant `Gale.run` ; les scripts aux filets GL l'épinglent.
**S5 change** : (1) les éditeurs quittent AWT ; leur `gale.backend=gl` part à la bascule (S5.4, Q-S5-3 (b) : ils suivent le défaut, Vulkan) ; (2) la règle « `awt` fait prendre
`gl` » et le refus `vulkan` + `awt` n'ont plus d'objet ; (3) la chaîne finit en `vulkan` + `sdl` → `gl` + `sdl` → échec nommé, plus
de `gl` + `awt` : `fallbackBackend` rouvre **une fenêtre SDL pour GL** (§2.8) ; (4) le défaut de GL devient `sdl` : toute application
non épinglée sous Xvfb (logiciel seul, donc GL) passe dans SDL, d'où les filets mis sous SDL **avant** la bascule (S5.3, S5.4).

## 2. Parité de la fenêtre SDL (S5-A)

### 2.1 Curseurs

- `window.sdl.SdlCursors` (pur) : un `switch` sans `default` sur `Cursor` (une valeur ajoutée ne compile pas sans sa forme), vers les
  **20 curseurs système** de SDL3 (`SDL_mouse.h`) : `arrow`, `leftArrow`, `info`, `help` → `DEFAULT` ; `destroy`, `spray`, `crossHair`
  → `CROSSHAIR` ; `cycle` → `PROGRESS` ; `wait` → `WAIT` ; `text` → `TEXT` ; `slideUpDown`, `resizeRow` → `NS_RESIZE` ;
  `slideLeftRight`, `resizeColumn` → `EW_RESIZE` ; `resizeUp` / `Down` / `Left` / `Right` → `N` / `S` / `W` / `E_RESIZE` ; les quatre
  `corner*` → `NW` / `NE` / `SW` / `SE_RESIZE` ; `pointer` → `POINTER` ; `move` → `MOVE` ; `notAllowed` → `NOT_ALLOWED` ;
  `resizeNwSe` → `NWSE_RESIZE` ; `resizeNeSw` → `NESW_RESIZE` ; `none` → `SDL_HideCursor`. Seuls **`grab` et `grabbing`** (SDL n'a pas
  de main) sont dessinés : le dessin d'`AwtCursors` (Java2D sur une `BufferedImage`, sans écran) part dans `window.CursorImages` (pur,
  le test du dessin d'`AwtCursorsTest` le suit), puis `SDL_CreateColorCursor` sur une `SDL_Surface` (`SDL_CreateSurfaceFrom`, déjà lié
  pour l'icône). SDL montre donc plus de formes natives qu'AWT, qui dessinait les doubles flèches et l'interdit.
- Faits sur le fil de la boucle à la première demande, gardés par valeur, détruits à la fermeture avant `SDL_Quit`. Pointeur capturé :
  le mode relatif le cache ; à la libération, la dernière forme demandée revient (comme AWT). Un curseur refusé (pas de thème) : le
  défaut et une ligne `DEBUG`.
- Liaisons : `SDL_CreateSystemCursor`, `SDL_CreateColorCursor`, `SDL_SetCursor`, `SDL_DestroyCursor`, `SDL_ShowCursor`,
  `SDL_HideCursor` ; valeurs de l'énumération vérifiées par `cc` dans `sdl-input-check.sh`.

### 2.2 Dépôt d'un autre programme

- `window.sdl.SdlDrop` (pur) : `SDL_EVENT_DROP_BEGIN` (sans position) → rien ; le premier `DROP_POSITION` → `ENTER`, les suivants →
  `OVER`, à `(x, hauteur − y)` multipliés par la densité ; `DROP_FILE` (un événement par fichier) et `DROP_TEXT` s'accumulent ;
  `DROP_COMPLETE` → `DROP` avec `DropData.ofFiles` ou `ofText` s'il y a eu des données, `LEAVE` sinon.
- **Perte 1, le genre** : SDL ne le dit qu'au dépôt (`data` nul pour `BEGIN` et `POSITION`, `SDL_events.h:936-946`). `ENTER` et `OVER`
  portent un genre nouveau, `DropData.Kind.UNKNOWN` (`DropData.SOME_DATA`) : `DragManager.payloadOf` d'ewol rend `null` pour lui, donc
  pas de cible en surbrillance ni d'acceptation pendant le glisser, et le dépôt lui-même est routé par son vrai genre
  (`DragManager.java:379-405`) : **rien à changer dans ewol**, qui pourra plus tard éclairer une cible `files` ou `text` pour un genre
  inconnu (sa décision). Écarté : faire passer tout glisser pour des fichiers (faux pour un texte).
- **Perte 2, le refus** : aucune fonction de SDL ne répond au programme source ; `acceptDrop` reste sans effet sous SDL, le pointeur du
  glisser montre « copie » partout sur la fenêtre, un dépôt qu'ewol refuse ne fait rien.
- **À établir en S5.0** en lisant la source de SDL 3.4.20 (x11, wayland) : une `text/uri-list` sans `file:` donne-t-elle `DROP_TEXT` ;
  un texte de plusieurs lignes est-il coupé en un `DROP_TEXT` par ligne (SDL 2 le faisait : les lignes sont alors rejointes par `\n`,
  et les lignes vides sont perdues) ; un glisser qui sort envoie-t-il `DROP_COMPLETE` sans données. Décalages de `SDL_DropEvent`
  attendus sur x86_64 (`windowID` 16, `x` 20, `y` 24, `source` 32, `data` 40), vérifiés par `cc`.

### 2.3 Pipette

`SdlWindow.canPickScreenColor` et `pickScreenColor` passent à un `ChainedScreenPicker` du portail seul (`PortalScreenPicker`, D-Bus
sur ses propres fils, aucun appel SDL : n'importe quel fil). Cela corrige aussi l'écart d'aujourd'hui (le jeu sous SDL n'a pas de
pipette). Sans portail (`unsupported()`), ewol cache l'œil (`ColorPickerDialog.java:552`). `-Dgale.pick.portal=false` des contrôles
veut alors dire « pas de pipette ». Sur la session de l'utilisatrice, le portail de labwc (`labwc-portals.conf`, `wlr.portal`
implémente `Screenshot`) : `PickColor` à essayer en S5.5. **Décidé (Q-S5-1 (a))** : le portail seul ; aucune capture X11, et
`AwtScreenPicker` part avec AWT (S5.6). Sous Wayland seul, une application ne peut pas lire l'écran : le portail est la seule voie
(et le seul filet sans portail est de cacher l'œil). **Non vérifié** : que `xdg-desktop-portal-wlr` (labwc, sway) implémente
`Screenshot.PickColor` ; il ne l'implémente peut-être pas (seulement `Screenshot`, la capture), auquel cas l'œil est caché sous
labwc comme sous tout portail sans `PickColor` : à constater en S5.5 et à écrire au §8.

### 2.4 Presse-papiers (décidé, Q-S5-2 (a) : texte par SDL, STD et SELECTION, dans son propre commit de S5.1)

Un `ClipboardBackend` dans `context` (lire, écrire un texte par `ClipboardList`), posé par `SdlWindow.open` à l'ouverture, retiré à la
fermeture ; `ClipBoard.set` / `get` / `request` passent par lui : `CLIPBOARD_STD` ↔ `SDL_SetClipboardText` / `SDL_GetClipboardText`,
`CLIPBOARD_SELECTION` ↔ `SDL_SetPrimarySelectionText` / `SDL_GetPrimarySelectionText` (chaînes rendues par `SDL_free`),
`CLIPBOARD_0` à `9` restent dans le processus. Texte seul : ewol ne demande rien d'autre. Fil de la boucle seulement (le fil GUI
d'ewol sous SDL) : d'un autre fil, une lecture ne touche pas SDL (un `WARN` une fois, la valeur du processus répond) et une écriture est
mise en file puis donnée à SDL par la boucle (réveillée), au plus tard avant la prochaine lecture de la boucle.
**« SDL n'a pas de texte » n'est pas « SDL n'a pas pu être interrogé »** : `get` rend `null` quand SDL répond qu'il n'a aucun texte (un
autre programme a copié une image, le propriétaire de la sélection est parti, le défaut x11 de SDL 3.4.20 du §8) et ne rend jamais le texte
resté dans le processus ; il ne se rabat sur lui que si SDL n'a pas pu être interrogé (autre fil) ou a refusé le texte (un pilote sans
sélection primaire). `SDL_EVENT_CLIPBOARD_UPDATE` (0x900) sans propriétaire (un autre programme a pris le presse-papiers) vide la copie du
processus de `CLIPBOARD_STD`. `ClipBoard.request` ne lit pas SDL : la lecture se fait une fois, dans le `get` du widget.
**Effet pour ewol** (le point « aucun changement côté ewol » de la première rédaction était faux) : `TextField.onEventClipboard`, que
`request` atteint désormais, lisait un `null` possible et n'insérait que le premier caractère ; il insère maintenant le texte entier au
curseur (sans supprimer la sélection) et ne fait rien sans texte ; `AppClipboard` n'a plus de copie à elle et s'appuie sur `ClipBoard`
(le processus garde déjà le dernier texte sans fenêtre système). `TextArea` ne reçoit pas `onEventClipboard`.

### 2.5 Écrans, position, densité

Ce que `SDL_S1.md` §2.8 prévoyait, jamais fait : `SDL_GetDisplays` → `MonitorInfo` (indice = rang, nom, `SDL_GetDisplayBounds`,
principal par `SDL_GetPrimaryDisplay`) ; `setMonitor(i)` → centrée sur l'écran (`SDL_WINDOWPOS_CENTERED_DISPLAY(id)`) ; `placed` donne
l'indice de `SDL_GetDisplayForWindow` (au lieu de -1) ; `SDL_EVENT_WINDOW_DISPLAY_CHANGED` → `monitorChanged`. Sans position demandée,
la fenêtre s'ouvre **centrée sur l'écran principal**, comme sous AWT (fenêtre faite cachée, placée, montrée ; ou les propriétés de
création de SDL : à choisir en S5.1). Aucun appelant hors de gale aujourd'hui : c'est l'API de gale qui ne doit pas mentir. Sous
Wayland natif, la position n'est ni lue ni posée (`SDL_S1.md` §5). Densité inchangée (pas de `HIGH_PIXEL_DENSITY`).

### 2.6 Économiseur d'écran, fin du processus

- `GaleApplication.setScreenSaverAllowed(boolean)` (et le champ de `WindowConfig`), **vrai par défaut** (ce que faisait AWT) : la
  fenêtre SDL appelle `SDL_EnableScreenSaver` après `SDL_Init` sauf si l'application a dit faux. dementia dit faux (ce qu'il a depuis
  S1.7 : une partie ne doit pas s'éteindre). Les scripts gardent `SDL_VIDEO_ALLOW_SCREENSAVER=1`.
- `Gale.run` rend le code pour toute fenêtre (sa javadoc perd le cas d'AWT). Les `main` qui l'ignorent sortent quand leurs fils
  s'arrêtent : un fil non démon qu'AWT masquait par son `System.exit` les tiendrait en vie. S5.4 le vérifie sur chaque éditeur (fermé
  par `tools/exit-check.sh`, qui envoie `WM_DELETE_WINDOW` avec `tools/x11-close.c`, le processus doit finir seul) ; `System.exit(Ewol.run(…))` reste le choix de chaque `main`.

### 2.7 Fil d'exécution

Comme S1 (§2.5) : tout appel SDL sur le fil de la boucle. `setCursorThreadGUI` et le presse-papiers y sont déjà (le fil GUI sous SDL) ;
les événements de dépôt et d'écran sont lus dans `handle` ; la pipette ne touche pas SDL.

### 2.8 Le choix de la fenêtre après S5

- S5.4 : `SdlWindowProvider.defaultFor(OPENGL)` vrai : `sdl` est la fenêtre par défaut des deux API. AWT reste joignable par
  `-Dgale.window=awt` jusqu'à S5.6.
- S5.6 : restent `sdl` (200) et `headless` (0). `-Dgale.window=awt` → `GaleStartException` avec un message dédié (« la fenêtre AWT est
  supprimée depuis S5 (`doc/SDL_S5.md`) : la fenêtre est `sdl` ; OpenGL se demande par `-Dgale.backend=gl` ») ; `setPreferredWindow`
  reste (pas de rupture ; nommer le défaut ne fait rien, `awt` donne le `WARN` des noms inconnus). Le repli de fenêtre de S1.7 (vers
  une autre fenêtre) n'a plus de cible et part ; reste `fallbackBackend` de R6bis, qui rouvre **une nouvelle `SdlWindow` sous GL** quand
  la fenêtre Vulkan ne s'ouvre pas (rien de la première ne reste : règle des faits de S1.7) ; `WindowContextFallbackTest` suit.
- Chaîne : `vulkan` + `sdl` → `gl` + `sdl` → `GaleStartException` qui nomme SDL3 (absente, sans vidéo, mauvais fil sous macOS). **SDL3
  devient une dépendance de toute application fenêtrée de gale** (éditeurs et exemples compris ; le jeu livre la sienne, S4).
- `headless` ne change pas : le backend nul et Vulkan hors écran, jamais GL.

### 2.9 Vérifications de S5-A

1. **Tests purs** (`mvn test`, sans SDL) : `SdlCursorsTest` (correspondance totale), `CursorImagesTest`, `SdlDropTest` (suites
   d'événements → `ENTER`, `OVER`, `DROP` fichiers ou texte, `LEAVE`), les écrans depuis des écrans factices, le routage de `ClipBoard`
   par un faux, `BackendsTest` (`sdl` défaut de GL, puis plus d'`awt`), `WindowContextFallbackTest`.
2. **`tools/sdl-input-check.sh`** (`offscreen`, sans X) : constantes, valeurs d'énumération et décalages nouveaux contre `cc` ;
   événements de dépôt poussés (`BEGIN`, `POSITION`, deux `FILE`, `COMPLETE` ; `BEGIN`, `COMPLETE` ; un `TEXT`) et ce que reçoit
   l'application.
3. **`tools/sdl-x11-input-check.sh`** (Xvfb à soi, `x11`) : chaque curseur posé sans erreur ; un Xvfb `+xinerama` à deux écrans :
   `monitors()` en donne 2, `setMonitor(1)` déplace la fenêtre (`xdotool getwindowgeometry`) ; presse-papiers aller-retour avec
   Tk et un petit programme SDL sur son propre Xvfb (Q-S5-2 (a) ; `xclip` n'est pas installé).
4. **Filets** (§5) et **l'essai à la main** (S5.5) pour ce que Xvfb ne montre pas : un vrai dépôt depuis le gestionnaire de fichiers,
   la méthode de saisie, les thèmes de curseurs, la pipette du portail, une session Wayland native si elle existe.

## 3. OpenGL par FFM (S5-B)

### 3.1 Le sous-ensemble

`tools/gl-subset.txt`, committé : les 127 fonctions (§1.7), plus `glGetStringi` (les extensions), plus `glDebugMessageCallback` et
`glDebugMessageControl` si S5.9 ; les constantes nommées ; les extensions lues (`GL_ARB_texture_filter_anisotropic`,
`GL_EXT_texture_filter_anisotropic`, `GL_ARB_polygon_offset_clamp`, `GL_KHR_debug`). Une fonction hors de la liste ne compile pas.

### 3.2 Le générateur

- `render.gl.gen.GlBindgen` (sources de test de `gale-gl`, JDK seul), compilé par `tools/gl-bindings.sh` avec `javac` comme
  `vk-bindings.sh`. Il lit `glcorearb.h` (1 278 prototypes `GLAPI … APIENTRY nom (…);` et 2 073 `#define GL_… 0x…` dans celui de
  libglvnd 1.7.0) et écrit `render.gl.ffi` : `Gl` (les constantes), `GlFunctions` (une instance par appareil : un `MethodHandle` par
  fonction en champ `final`, une méthode Java par fonction, les types C en javadoc : `GLenum`, `GLint`, `GLuint`, `GLsizei` → `int` ;
  `GLfloat` → `float` ; `GLboolean` → `byte` ; `GLintptr`, `GLsizeiptr`, `GLuint64` → `long` ; pointeurs et `GLsync` →
  `MemorySegment`), avec `BINDINGS_FINGERPRINT` (le générateur et la liste) et `BINDINGS_CONTENT_HASH` (les fichiers écrits), et le
  condensé de l'en-tête lu (`glcorearb.h` n'a pas de numéro de version).
- **Contrôle par `cc` avant d'écrire** : un programme C sur `glcorearb.h` (`GL_GLEXT_PROTOTYPES`) imprime chaque constante (comparée),
  et pour chaque fonction `_Static_assert(__builtin_types_compatible_p(__typeof__(&glX), RET (APIENTRY *)(ARGS)), "glX")` avec les
  types C que le générateur a déduits : un argument mal lu arrête la compilation ; rien n'est écrit sur une différence (sortie 1).
- **Fait en S5.7** : paquets `render.gl.ffi` (généré : `Gl`, `GlFunctions`, `GlProcAddress`) et `render.gl.gen` (sources de test : `GlBindgen`, `GlHeader`) ; le détail et les écarts avec ce texte sont au §8.
- `GlBindingsFreshTest` (`mvn test`, sans `libGL`) : empreinte et condensé du contenu ; avec un en-tête de même condensé installé,
  régénération en mémoire comparée à l'octet (comme `VkBindingsFreshTest`).
- **Pourquoi `glcorearb.h` plutôt que `gl.xml`** (Q-S5-5) : `gl.xml` n'est pas installé sur ce poste (cherché : absent, aucun paquet),
  `glcorearb.h` l'est (libglvnd, déjà là pour toute construction GL) ; Khronos le génère depuis `gl.xml` (licence MIT) ; il tient
  exactement le cœur ≤ 4.6 et les extensions ARB/KHR, ce que gale appelle ; des prototypes C se lisent en une centaine de lignes, là où
  le XML veut un lecteur de registre (`VkRegistry`, 508 lignes). L'autre voie : un `gl.xml` épinglé dans `tools/` (≈ 2 Mo,
  Apache-2.0), lu comme `vk.xml`.

### 3.3 Chargement des fonctions, capacités

- *(S5.7 : l'interface de chargement est `GlProcAddress`, l'appel `new GlFunctions(provider, criticalCalls)` puis `linkOptional(version, extensions)` ; §8.)*
- `GlBackendProvider.create` : la surface est une `GlContextSurface` (la seule après S5.6) ; `GlFunctions.load(surface::procAddress)`
  sur le fil de rendu, contexte courant, **par appareil** (`GlDevice` la garde : sous WGL les adresses sont propres au contexte ; sous
  GLX et EGL non, sans dommage). Plus d'état statique, plus de propriété `explicitInit`, plus rien à rendre à la fermeture : toute la
  mécanique de S1.4 (`GlContextLoader`, son état global, sa couture) disparaît.
- `GlCaps` (nouveau, analyse pure testée) : version par `glGetIntegerv(GL_MAJOR_VERSION / GL_MINOR_VERSION)`, profil par
  `GL_CONTEXT_PROFILE_MASK`, extensions par `GL_NUM_EXTENSIONS` et `glGetStringi` ; remplace `OpenGL45`, `OpenGL46` et les trois
  extensions de `GlDevice`.
- **Adresses nulles** : EGL rend 0 pour une fonction inconnue, GLX rend une adresse pour n'importe quel nom. Donc : la version d'abord
  (le refus sous 4.5 reste celui d'aujourd'hui, avec version et moteur) ; puis chaque fonction du sous-ensemble 4.5 doit être non nulle
  (refus qui les nomme) ; les fonctions 4.6 ou d'extension ne sont liées que si la version ou l'extension le dit, sinon leur poignée
  lève une exception qui nomme la fonction.

### 3.4 Mémoire, chaînes, tableaux

`GlScratch` par appareil (arène confinée au fil de rendu, allocation en pile remise à zéro par marque), comme `VkScratch` ; il remplace
`MemoryStack` et les surcharges de LWJGL : `glShaderSource` (chaînes et longueurs), `glObjectLabel`, `glPushDebugGroup`,
`glGetProgramInfoLog` / `glGetShaderInfoLog` / `glGetString` (lus par `reinterpret(…).getString(0)`), `glGetActiveAttrib` /
`glGetActiveUniform`, `glCreate*` (un entier en sortie), `glDelete*` (un entier en entrée). Ces aides écrites à la main vivent dans
`render.gl`, jamais dans le code généré. Les tableaux des uniformes (≤ 16 flottants, un bloc de poussée ≤ 128 octets) : copiés dans
l'arène, ou passés en segments du tas avec `Linker.Option.critical(true)` ; mesuré en S5.8, le plus simple gagne à coût égal.

### 3.5 Coût des appels

LWJGL appelle par JNI ; un appel descendant de FFM coûte autant, et `Linker.Option.critical(false)` gagne 2 à 3 ns par appel (mesuré
pour les `vkCmd*` sur ce poste, `RENDER_VULKAN.md:1045-1046`). Même règle que Vulkan : **critique** pour les appels courts qui ne
bloquent ni ne rappellent (états, liaisons, `glProgramUniform*`, `glViewport`, `glScissor`, les réglages `glVertexArray*` et
`glNamed*` sans lecture) ; **jamais** pour `glClientWaitSync`, `glReadPixels`, `glGetTextureSubImage`, `glMapNamedBufferRange`, la
compilation et l'édition de liens, `glGetError` (un appel critique tient le fil hors des points de sûreté du ramasse-miettes) ; et
**aucun** quand un rappel de débogage est posé (S5.9 : le pilote peut rappeler pendant l'appel). **`glDraw*` et `glUseProgram` restent des appels ordinaires : S5.8 a mesuré (section 8)** : un dessin peut compiler une variante de shader (llvmpipe, radeonsi) ou attendre `glthread` dans l'appel, hors point de sûreté ; S5.8 les marque (`-Xlog:safepoint`, `GlDrawCost`) seulement si la mesure le permet. `GlBindgenTest` verrouille la règle. **Garde** : `glDebugMessageCallback` d'une table `criticalCalls` lève `IllegalStateException` pour un rappel non nul (un rappel synchrone pendant un appel critique ferait planter la JVM) ; S5.8/S5.9 : poser le rappel sur une table `criticalCalls=false`, et ne jamais mêler un rappel de débogage LWJGL à des appels critiques sur un même contexte pendant la transition de S5.8. Deux jeux de poignées, comme
`VkDeviceFunctions(…, criticalCommands)`. Mesure en S5.8 : une étape `GlDrawCost` de `gl-device-check.sh` (N dessins d'une passe,
ns par dessin, LWJGL contre FFM normal contre FFM critique, alternés et préchauffés comme R6.5) ; l'utilisatrice juge sur son GPU
(S5.11 ; R6bis a noté GL ≈ 158 images/s sur sa Radeon 780M à 165 Hz, `RENDER_BACKENDS.md:322`).

**Réserve `glthread` (revue de S5.8) : par défaut les appels courts ne sont PAS critiques.** Avec Mesa `glthread` (radeonsi), un appel d'état est mis en file
dans un lot et peut attendre qu'il y ait de la place dans la file, derrière des dessins qui compilent des variantes de shader : c'est la raison pour laquelle `glDraw*` reste
ordinaire, et elle vaut aussi pour `glEnable`, `glBind*`, `glProgramUniform*`, `glViewport`, `glNamedFramebufferTexture*`. `GlDrawCost` n'a tourné que sur llvmpipe, qui n'a pas
de `glthread`. La table critique reste générée et le mécanisme (`GlDevice(provider, cache, criticalCalls)`) aussi, mais `-Dgale.gl.critical` vaut `false` par défaut ;
`-Dgale.gl.critical=true` la remet, pour la mesure de S5.11 sur la Radeon : `GlDrawCost` (appels d'état compris) en critique contre ordinaire, avec le temps d'arrivée au point de
sûreté, puis décision du défaut.

### 3.6 Débogage (S5.9, facultatif)

Aujourd'hui aucun rappel (§1.7). Avec FFM, sous `gale.debug` : contexte de débogage (`SDL_GL_CONTEXT_FLAGS` =
`SDL_GL_CONTEXT_DEBUG_FLAG`), `glEnable(GL_DEBUG_OUTPUT_SYNCHRONOUS)`, `glDebugMessageCallback` sur un *upcall stub*
(`Linker.upcallStub`, arène de l'appareil ; le rappel journalise avec le nom de l'objet, ne lève jamais, compte, comme
`VkDebugMessenger`), liaison non critique. Pas nécessaire à la parité : le chemin LWJGL n'en avait pas. **Fait en S5.9 (§8).**

### 3.7 OpenGL sans écran

Aujourd'hui : Xvfb + GLX + llvmpipe, par le canevas d'AWT (`gl-device-check.sh`, la première moitié de `render-api-check.sh`, les
filets non épinglés) ou par SDL `x11`. Après S5 :

- **SDL `x11` sur Xvfb** pour les filets (§1.4) : références faites par GLX, `xdotool` nécessaire (pointeur garé, entrées).
- **SDL `offscreen` + EGL**, sans serveur X (sonde §8) : OpenGL 4.6 de compatibilité sur llvmpipe, 4 échantillons accordés. Il faut
  `LIBGL_ALWAYS_SOFTWARE=1` **et** `__EGL_VENDOR_LIBRARY_FILENAMES` vers `50_mesa.json` : sans le premier, le pilote `offscreen` a pris
  le GPU AMD de ce poste (radeonsi) ; les scripts posent les deux et exigent `llvmpipe` dans la ligne `Render:`. Proposé pour
  `gl-device-check.sh` et `render-api-check.sh` (plus de Xvfb) si S5.0 donne la grille à 0 px contre GLX ; les filets restent sur `x11`.

### 3.8 Ce qui part avec LWJGL

`GlContextLoader` (201) et `GlContextLoaderTest` (240), les dépendances de `gale-gl/pom.xml:157-186` et ses profils de natifs
(commentés), `ModuleBoundary.LWJGL`, les mentions de `-Dorg.lwjgl.opengl.explicitInit` (`RUNTIME.md`, dementia `smoke.sh:66`,
`CLAUDE.md:82`). Dans dementia : les natifs de LWJGL et `-Dorg.lwjgl.librarypath` du paquet, `jdk.unsupported` si `jdeps` ne le
demande plus (la construction échoue sur un module imprévu, `tools/dist/modules.txt`), les lignes de licence ; `PACKAGING_S4.md` ne
défend plus `-Djava.awt.headless` au lanceur.

## 4. Suppressions et cliquets

| Quoi | Lot | Cliquet ou test |
|---|---|---|
| `window.awt` (14 fichiers), ses 8 tests, la ligne `awt` des services, `GlAwtSurface`, `GlAwtSurfaceFactory`, `GlSwapInterval` (+ test), `lwjgl3-awt` et `lwjgl-jawt` | S5.6 | **`AwtWindowRatchetTest`** (nouveau, base) : aucune source principale des quatre modules n'importe ni n'écrit en entier `javax.swing.*`, `java.awt.event.*`, `java.awt.dnd.*`, `java.awt.datatransfer.*`, `java.awt.im.*`, ni `java.awt.{Frame, Window, Dialog, Component, Container, Canvas, Robot, Toolkit, EventQueue, KeyboardFocusManager, GraphicsEnvironment, GraphicsDevice, MouseInfo, Cursor}` ; permis : `java.awt.image.*`, `java.awt.geom.*`, `Graphics`, `Graphics2D`, `Color`, `RenderingHints`, `BasicStroke`, `Rectangle` |
| AWT dans dementia : `LaunchWindow` (`awt` refusé, sortie 2 et le message de §2.8), `OptionHelp`, `CrashReport.windowHint`, `releaseFocusTraversalKeys`, `smoke.sh` / `reference-images.sh` / `k1smoke.sh` / `smoke-inputs.sh` (plus de valeur `awt`), `RUN.md`, `CLAUDE.md` | S5.6 | `LaunchWindowTest`, `CrashReportTest` adaptés |
| `-Dgale.window=awt`, le repli de fenêtre de S1.7 | S5.6 | `BackendsTest`, `WindowContextFallbackTest` |
| LWJGL : `GlContextLoader`, les dépendances, `org.lwjgl` dans `gale-gl` | S5.8 | `RenderApiLwjglRatchetTest` → **« aucun `org.lwjgl` dans gale »** (sources des quatre modules, classes compilées) ; `GaleGlBoundaryTest` s'inverse (LWJGL absent comme ailleurs) ; `BackendSeamRatchetTest` garde la couture `render.gl` / `render.vk` ; les `FacadeBanTest` d'aval inchangés |
| Paquet de dementia : natifs LWJGL, `-Dorg.lwjgl.librarypath`, licences, `jdk.unsupported` si `jdeps` le permet | S5.10 | `dist-check.sh` (modules et planchers de glibc) |

La fenêtre `headless`, `java.desktop` (images, `javax.sound` d'orchestra, batik) et `dbus-java` (le portail) restent.

## 5. Sous-lots

**Filets.** *Filet rapide* : gale `render-api-check.sh` et `gl-device-check.sh`, dementia `reference-images.sh compare` (9 scènes).
*Filet GL complet* : le rapide, plus ewol `ui-reference.sh` (24), ege `scene-check.sh` (6 et `widgetoff`), eMF (16) et ZK (18)
`editor-reference.sh`. Tous `REF_FUZZ=0 REF_MAX_PIXELS=0`, sous `lourd -c`, en arrière-plan, un à la fois, sortie dans un fichier.
**Aucun réenregistrement prévu** : S5-A ne change que la fenêtre (déjà prouvé à 0 px pour 43 scènes sur 73), S5-B les mêmes appels au
même pilote (tout écart est un défaut). Un écart d'ewol ou d'ege sous SDL dont la cause est dans le dessin et non dans le dispositif
arrête le lot et remonte à l'utilisatrice, qui seule décide d'un réenregistrement. La galerie d'ewol n'est pas un filet : `site-capture.sh`
prend `-Dgale.gl.samples=1` pour garder ses images (ou 4, au choix de la session ewol).

Ordre : S5.0 → S5.1 → S5.2 → S5.3 (par dépôt, en parallèle) → S5.4 → S5.5 → S5.6 → S5.8 → S5.9 → S5.10 → S5.11 ; S5.7 dès S5.0, en
parallèle de S5.1 à S5.6. Petits commits, `git pull --rebase`, jamais de poussée forcée : une autre session travaille dans gale et
dementia.

| Lot | Dépôts, commits, taille | Contenu | Prouvé par | En parallèle |
|---|---|---|---|---|
| **S5.0** sonde | aucun commit ; faits au §8 | (1) ewol 24 et ege 6 sous `-Dgale.window=sdl -Dgale.backend=gl -Dgale.gl.samples=1` et l'environnement d'`editor-reference.sh` (copies de scratch des scripts) : 0 px, sinon la cause ; (2) la grille de `render-api-check.sh` sous `offscreen` + EGL contre GLX ; (3) les 20 curseurs système et un curseur en couleur sous `x11` ; (4) la source de SDL 3.4.20 pour le dépôt (§2.2) ; (5) le presse-papiers sous Xvfb si Q-S5-2 (a) | les sorties ; un écart change ce texte avant S5.1 | S5.7 |
| **S5.1** parité SDL | gale 3–4 (curseurs ; dépôt ; pipette, écrans, centrage, économiseur ; presse-papiers dans son propre commit, Q-S5-2 (a)) ; ≈ 1 000 lignes avec les tests, ≈ 17 fonctions SDL de plus (49 liées aujourd'hui) | §2.1 à §2.7 | tests purs, `sdl-input-check.sh`, `sdl-x11-input-check.sh` (Vulkan et `--backend gl`), `vk-swapchain-check.sh` ; AWT inchangé : filet rapide | S5.7 |
| **S5.2** contrôles GL de gale sans AWT | gale 2 ; ≈ 300 lignes | `GlDeviceSmoke` et `RenderApiCheck` dans une `SdlWindow` (`x11` sur Xvfb, ou `offscreen` si S5.0 le permet) ; `render-api-check.sh` : `sdl` par défaut, `awt` gardé jusqu'à S5.6 | la grille et `gl-device-check.sh` (31 PASS) à 0 px contre le passage AWT d'avant, deux fois | S5.7, S5.3 |
| **S5.3** filets sous SDL | scripts seuls : ewol 1, ege 1, dementia 1, eMF 1, ZK 1, eFlora / eArchi / eFauna 1 chacun ; petit | épingler `sdl`, `-Dgale.gl.samples=1`, l'environnement de SDL, le pointeur garé ; `REF_WINDOW` de dementia et `k1smoke.sh` en `sdl` par défaut (`awt` gardé pour comparer jusqu'à S5.6) | filet GL complet sous SDL : 73 scènes à 0 px ; `lab-smoke.sh` à 0 ; vues K1 regardées | par dépôt, chacun sa session |
| **S5.4** bascule | gale 1 (+ `RUNTIME.md`) ; eMapFactory 1 et eMapFactoryZeroK 1 (Q-S5-3 (b)) ; petit | `SdlWindowProvider.defaultFor(OPENGL)` vrai ; les éditeurs retirent leur `gale.backend=gl` et suivent le défaut (Vulkan, GL en repli), **sans essai à la main préalable** ; leurs filets (`editor-reference.sh`) gardent GL épinglé | `BackendsTest` ; éditeurs 25 s sous Xvfb (`in the window 'sdl'`), fermés par `xdotool windowclose`, le processus finit seul (sous Vulkan sur lavapipe, puis `--backend gl`) ; `Showcase` d'ewol ; `smoke.sh` ; les `lab-smoke.sh` ; filet rapide | S5.7 |
| **S5.5** essai à la main | aucun ; faits au §8 | l'utilisatrice, sur son écran : les deux éditeurs (curseurs des panneaux et séparateurs, champs avec touches mortes et méthode de saisie, pipette, molette avec modificateurs, glisser au milieu et à droite, plein écran, fermeture), le `Showcase` d'ewol (pages Curseurs, Glisser-déposer avec un fichier du gestionnaire de fichiers), une partie ; le pilote vidéo dit par le journal ; les éditeurs sont alors jugés sous Vulkan, leur défaut depuis S5.4 | son verdict ; ouvre S5.6 | S5.7 |
| **S5.6** suppression d'AWT | gale 3 (paquet et tests ; `gale-gl` et pom ; choix, messages, cliquet), dementia 2 (code ; outils et docs) ; ≈ −3 500 lignes | §4, lignes AWT | `mvn test` complet de gale et de dementia ; filet GL complet ; `smoke.sh`, `smoke-inputs.sh` ; éditeurs compilés et lancés | S5.7 |
| **S5.7** générateur GL | gale 2 (générateur, liste, script, test de fraîcheur ; puis les liaisons générées, sans appelant) ; ≈ 700 lignes + le code généré | §3.1, §3.2 | `tools/gl-bindings.sh` (0 écart avec `cc`), `GlBindingsFreshTest` | dès S5.0 ; **fait le 2026-12-13**, voir §8 |
| **S5.8** `gale-gl` en FFM | gale 4–6 : (a) `GlFunctions` chargées à la création de l'appareil, `GlCaps`, `GlScratch`, `GlDrawCost` ; (b–d) les classes par groupes (états et écrivain ; programmes ; passes, frames, envois, cibles, formats), LWJGL et FFM côte à côte sur le même contexte courant ; (e) LWJGL retiré, cliquets inversés | §3.3 à §3.5, §3.8 | chaque commit : filet rapide ; (a) et (e) : filet GL complet, `mvn test` complet, coût d'un dessin | non : tout `render.gl` ; prévenir l'autre session |
| **S5.9** débogage GL | gale 1 ; petit | §3.6 | `gl-device-check.sh` sous `gale.debug` : un message provoqué reçu avec le nom de l'objet, 0 autre (**fait 2026-12-14, §8**) | après S5.8 |
| **S5.10** paquet | dementia 1–2 ; petit | §3.8 | `dist-check.sh` ; `dist-smoke.sh` (Docker, réseau : l'utilisatrice) | après S5.8 |
| **S5.11** essai sur son GPU | aucun | le jeu et un éditeur sous `--backend=gl` : images par seconde avant et après S5.8 ; Vulkan inchangé ; `GlDrawCost` sur sa Radeon, appels d'état critiques contre ordinaires (`-Dgale.gl.critical`), puis décision du défaut | son verdict | — |

## 6. Risques

- **XWayland ou Wayland natif.** Sous labwc SDL a pris `x11` (S1.6). Ailleurs (GNOME, KDE) SDL peut prendre Wayland natif (sa règle
  exacte n'est pas vérifiée ici) : position ni lue ni posée (`setMonitor` et le centrage inertes), icône par `xdg-toplevel-icon` ou par
  le fichier `.desktop` de l'identifiant, curseurs par `cursor-shape-v1`, souris relative par les protocoles du compositeur,
  presse-papiers lié au focus, échelle fractionnaire agrandie par le compositeur (floue). AWT passait toujours par XWayland. Décidé (Q-S5-4 (a)) : SDL choisit, `SDL_VIDEO_DRIVER` est l'échappatoire.
- **Presse-papiers sous Wayland** (Q-S5-2 (a)) : une écriture sans focus peut échouer sans bruit ; lu au collage seulement. Sous X11,
  le contenu part avec l'application sans gestionnaire de presse-papiers, comme pour tout client X.
- **Saisie de texte dans les éditeurs.** Sous SDL, les champs d'ewol ont les touches mortes et la méthode de saisie (AWT n'avait ni
  l'une ni l'autre) ; sans `SDL_SetTextInputArea`, la fenêtre des candidats se place au coin de la fenêtre ; la composition en cours
  (`TEXT_EDITING`) n'est pas montrée dans le champ. À juger en S5.5.
- **Haute densité** : inchangée (pas de `HIGH_PIXEL_DENSITY`) ; sous Wayland natif mis à l'échelle, flou.
- **Plusieurs écrans** : l'ordre des écrans de SDL n'est pas celui d'AWT (aucune application n'enregistre d'indice) ; le plein écran
  prend l'écran de la fenêtre.
- **Drapeaux du contexte GL.** SDL demande un profil de compatibilité sans version : Mesa et NVIDIA donnent 4.6 ; macOS plafonne la
  compatibilité à 2.1 (hors sujet, D2). Par EGL (Wayland natif, `offscreen`) : Mesa oui (sonde §8), l'EGL de NVIDIA à vérifier sur une
  machine qui l'a, jamais dans un contrôle.
- **GLX et EGL** : même pilote Mesa, mais intervalle d'échange par surface sous EGL, relu par `SDL_GL_GetSwapInterval` (le plancher D9
  couvre un pilote qui ment) ; visuels multi-échantillons (Xvfb en donne 4 à SDL : les scripts épinglent 1) ; `glXGetProcAddress` rend
  une adresse pour tout nom (§3.3).
- **Performance** : FFM égal ou meilleur que JNI ; les poignées en champs `final` d'instance ne sont pas repliées en constantes (comme
  pour Vulkan, mesuré acceptable en R6.5) ; un appel critique mal choisi bloquerait le ramasse-miettes (règle §3.5). Mesuré en S5.8,
  jugé en S5.11.
- **SDL3 obligatoire** pour les éditeurs et les exemples : paquet `sdl3` sur les postes (déjà là pour le jeu) ; sans lui, un échec
  clair au lieu du repli sur AWT.
- **Fin des éditeurs** sans le `System.exit` d'AWT (§2.6) ; **économiseur d'écran** (§2.6) ; **pertes du dépôt** (§2.2) ; **pipette**
  sans portail (Q-S5-1 (a) : l'œil est caché).
- **Deux sessions** dans gale et dementia : S5.6 touche le choix et `window`, S5.8 tout `render.gl` ; petits commits, prévenir avant.

## 7. Questions

Décidées par l'utilisatrice le 2026-12-13 ; les sous-lots (§5) et les sections citées en tiennent compte.

| # | Question | Réponse (2026-12-13) |
|---|---|---|
| Q-S5-1 | La pipette d'écran sans portail (X11 sans `xdg-desktop-portal`, Windows et macOS plus tard) ? | **(a) le portail seul** (`Screenshot.PickColor` du portail xdg) : `AwtScreenPicker` part avec AWT, aucune capture X11 ; sans portail, ewol cache l'œil (`ColorPickerDialog`), la saisie de la couleur reste. Sous Wayland seul, une application ne peut pas lire l'écran : le portail est la seule voie. Que `xdg-desktop-portal-wlr` implémente `PickColor` n'est **pas vérifié** (§2.3, S5.5). Écartés : (b) un sélecteur SDL sur capture X11 par FFM ; (c) garder `AwtScreenPicker`. |
| Q-S5-2 | Le presse-papiers système (aucune fenêtre ne l'a aujourd'hui) ? | **(a) oui**, en texte, `CLIPBOARD_STD` et `CLIPBOARD_SELECTION` par SDL, **dans son propre commit de S5.1** (§2.4) ; la session ewol est prévenue avant le commit. Écarté : (b) non. |
| Q-S5-3 | Les éditeurs gardent-ils `gale.backend=gl` (posé par R6bis parce qu'ils étaient dans AWT) ? | **(b) non** : les éditeurs retirent `gale.backend=gl` à la bascule (S5.4) et suivent le défaut (Vulkan, GL en repli), **sans essai à la main préalable** ; leurs filets épinglent déjà GL. Écarté : (a) garder GL jusqu'à un essai sous Vulkan. |
| Q-S5-4 | Pilote vidéo : laisser SDL choisir, ou préférer `x11` ? | **(a) laisser SDL choisir** (ce que fait le jeu depuis S1.7), `SDL_VIDEO_DRIVER` en échappatoire, documenté dans `RUNTIME.md` ; un essai Wayland natif dès qu'une session le donne. Écarté : (b) `x11,wayland` demandé par gale. |
| Q-S5-5 | Source des liaisons OpenGL ? | **(a) `/usr/include/GL/glcorearb.h`** (libglvnd, installé), vérifié par `cc` sur le même en-tête (§3.2) ; décidé par la session principale (`gl.xml` n'est pas installé). Écarté : (b) un `gl.xml` épinglé dans `tools/`. |

## 8. Faits

Chaque sous-lot écrit ici ses commits, ses écarts avec ce texte, ce que ses vérifications ont montré et ce que le suivant doit savoir.

### Sonde du 2026-12-13 (écriture de ce document)

Un programme C de scratch (SDL3 3.4.20, `SDL_HINT_VIDEO_DRIVER=offscreen`, profil de compatibilité, 8 bits par canal, alpha 0,
profondeur 24, double tampon, fenêtre `SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN` de 64 x 64, `SDL_GL_CreateContext`, `glGetString` et
`glGetIntegerv` par `SDL_GL_GetProcAddress`), sans `DISPLAY` ni `WAYLAND_DISPLAY`, `XDG_RUNTIME_DIR` vide, bus de session inexistant,
`__EGL_VENDOR_LIBRARY_FILENAMES=/usr/share/glvnd/egl_vendor.d/50_mesa.json` :

1. Avec `LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe` : pilote `offscreen`, `llvmpipe (LLVM 23.1.5, 256 bits)`, **`4.6
   (Compatibility Profile) Mesa 26.3.1`**, `GL_CONTEXT_PROFILE_MASK` = 2 (compatibilité), 0 échantillon ; avec 4 échantillons demandés,
   4 accordés. `glDebugMessageCallback` et `glClipControl` ont une adresse. Mesa écrit une fois `MESA-EGL: warning: Not allowed to force
   software rendering when API explicitly selects a hardware device.` et donne pourtant llvmpipe.
2. Sans `LIBGL_ALWAYS_SOFTWARE` : `AMD Radeon 780M Graphics (radeonsi, …)` : le pilote `offscreen` prend le premier périphérique EGL
   matériel. Un contrôle doit donc poser les deux variables et vérifier le moteur (jamais le NVIDIA : son fichier de fournisseur EGL
   n'est pas chargé avec la variable ci-dessus).
3. Non fait : la comparaison des pixels entre ce chemin et GLX sur Xvfb (S5.0, point 2).

### S5.7, le générateur GL (2026-12-13, gale, sans appelant : `gale-gl` n'est pas encore passé aux liaisons)

Commits : générateur et liste ; liaisons générées avec leur test de fraîcheur ; contrôle sur llvmpipe ; documentation. Aucun fichier de
`render.gl` (hors du nouveau paquet), de `context`, ni de `render.vk` touché.

- **Fichiers.** `tools/gl-subset.txt` (la liste), `tools/gl-bindings.sh` (compile `GlHeader` et `GlBindgen` par `javac`, sans Maven, les
  lance depuis `gale-gl`), `tools/gl-bindings-check.sh` (voir plus bas) ; sources de test de `gale-gl` : `render/gl/gen/GlHeader` (lecteur
  de `glcorearb.h`, 178 lignes), `GlBindgen` (sélection, émission, programme C, outil ; JDK seul), `GlBindingsFreshTest`, `GlBindgenTest` ;
  `render/gl/ffi/GlFunctionsTest`, `GlBindingsRun` ; liaisons commises : `gale-gl/src/main/.../render/gl/ffi/` (`Gl`, `GlFunctions`,
  `GlProcAddress`, 2 494 lignes, **jamais à la main**).
- **La liste (`gl-subset.txt`).** Lignes `function NOM [critical] [also=EXTENSION]`, `constant NOM`, `extension NOM [name-only]`.
  **130 fonctions** : les 120 de `render.gl`, les 7 des tests, plus `glGetStringi`, `glDebugMessageCallback`, `glDebugMessageControl`
  (S5.8 et S5.9) ; **208 constantes** : les 176 de `render.gl`, les 10 des tests, 22 pour la suite (version et profil du contexte,
  extensions, anisotropie, sortie de débogage, résultats d'un `glClientWaitSync`, `GL_TRUE`) ; **4 extensions** :
  `GL_ARB_polygon_offset_clamp`, `GL_ARB_texture_filter_anisotropic`, `GL_KHR_debug` et `GL_EXT_texture_filter_anisotropic` en
  `name-only` (cette dernière n'est que dans `glext.h`, le nom seul est lié, la liste le dit). **55 fonctions `critical`** (59 avant la revue) : les états,
  liaisons, `glProgramUniform*`, `glViewport`, `glScissor`, les réglages `glVertexArray*`, `glNamedFramebuffer*` sans lecture,
  `glSamplerParameter*` ; `GlBindgenTest` garde que ne le sont jamais `glClientWaitSync`, `glReadPixels`, `glGetTextureSubImage`,
  `glMapNamedBufferRange`, la compilation et l'édition de liens, `glGetError`, les lectures, les envois de données, `glShaderSource`,
  les fonctions de débogage (§3.5).
- **Ce qui est généré.** `Gl` : constantes (`int` jusqu'à 32 bits, `long` au-delà : `GL_TIMEOUT_IGNORED`), noms des extensions
  (`Gl.GL_KHR_DEBUG_EXTENSION_NAME`), `BINDINGS_FINGERPRINT`, `BINDINGS_CONTENT_HASH`, `HEADER_DIGEST` (condensé SHA-256 des octets
  de `glcorearb.h`, qui n'a pas de numéro de version), `REQUIRED_VERSION` (45) et les aides `link`, `missing`, `rethrow`.
  `GlProcAddress` : l'interface fonctionnelle `MemorySegment procAddress(String name)` (adresse nulle si inconnue) : c'est là que
  S5.8 branche `SDL_GL_GetProcAddress`. `GlFunctions` : un champ `MethodHandle` et une méthode Java par fonction, types C en javadoc
  (`GLenum`, `GLint`, `GLuint`, `GLsizei`, `GLbitfield` → `int` ; `GLfloat` → `float` ; `GLboolean` → `byte` ; `GLintptr`,
  `GLsizeiptr`, `GLuint64` → `long` ; pointeurs, `GLsync`, `GLDEBUGPROC` → `MemorySegment`) ; une fonction hors de la liste n'existe pas.
- **Chargement (écart avec §3.3).** `new GlFunctions(provider, criticalCalls)` lie sur le fil du contexte les 129 fonctions jusqu'à
  OpenGL 4.5 ; il **ne lève rien** : `missing()` donne celles que le chargeur ne connaît pas (c'est à l'appelant de refuser, avec la
  version et le moteur, comme le veut §3.3). La version se lit avec `glGetIntegerv` / `glGetString`, qui sont de ces 129 ; puis
  `linkOptional(version, extensions)` lie une fois les fonctions de la version 4.6 ou d'une extension (seule `glPolygonOffsetClamp` aujourd'hui,
  `also=GL_ARB_polygon_offset_clamp`) et rend les noms que le chargeur ne connaît pas ; l'appel d'une fonction optionnelle non liée lève
  une `RenderException` qui la nomme ; celui d'une fonction listée par `missing()` une `NullPointerException`. `criticalCalls` vrai lie les
  fonctions marquées `critical` avec `Linker.Option.critical(false)` ; faux (rappel de débogage posé, S5.9) aucune. **Deux jeux de
  poignées = deux instances** de `GlFunctions` (§3.5). La liste de `GlCaps` se fait donc dans cet ordre : fonctions de base, version,
  extensions, `linkOptional`.
- **Vérifications de `gl-bindings.sh`** (rien n'est écrit sur un écart, sortie 1 ; 2 pour un outil absent) : un programme C sur
  `glcorearb.h` (`GL_GLEXT_PROTOTYPES`) qui (1) pour **chaque prototype** garde un `_Static_assert(__builtin_types_compatible_p(
  __typeof__(&glX), RET (APIENTRYP)(ARGS)))` avec les types tels que le lecteur les a lus (un argument mal découpé ne compile pas) ;
  (2) imprime taille et classe (`__builtin_classify_type` : entier, réel, pointeur) de chaque type OpenGL passé par valeur, comparées à
  la table du générateur (`GLsizeiptr` en `int` ferait une différence : essayé) ; (3) imprime chaque constante, comparée à la valeur lue ;
  (4) exige que chaque extension de la liste soit déclarée par l'en-tête (`#ifndef`), sauf `name-only`. Sortie actuelle : `130 prototypes,
  12 types, 208 constants checked against cc`. Aucune bibliothèque OpenGL n'est chargée ni liée.
- **Tests de `mvn test`** (sans `libGL`) : `GlBindingsFreshTest` (4 : empreinte de la liste et des sources du générateur ; condensé des
  fichiers committés ; sa propre ligne n'est pas condensée ; régénération en mémoire comparée à l'octet **si** l'en-tête installé a le
  condensé de celui des liaisons, sinon ignorée avec le message qui le dit), `GlBindgenTest` (9, sur un petit en-tête : blocs, types,
  options de la liste, obligatoire ou optionnel, `critical`, mot-clé Java renommé, erreurs), `GlFunctionsTest` (7, avec des chargeurs
  factices : la liaison des seules fonctions ≤ 4.5 par le constructeur, `missing()` dans l'ordre, `linkOptional` selon la version et
  l'extension, et des appels dans des *upcall stubs* Java qui prouvent l'ordre et le genre des arguments et du résultat : `int`,
  `MemorySegment`, `long`, `float`).
- **`tools/gl-bindings-check.sh`** (après `mvn -o test-compile`, sous `lourd -c`) : `GlBindingsRun` fait un contexte OpenGL 4.5 core par
  EGL, plateforme **surfaceless** de Mesa (ni fenêtre, ni X, ni Wayland), lie les fonctions par `eglGetProcAddress`, puis compile et lie un
  programme, écrit et relit un tampon, dessine un triangle plein écran avec un uniforme dans un framebuffer et relit le pixel, avec les
  appels critiques puis sans, attend une barrière : **19 PASS**, `glGetError` à 0 avant et après. **Logiciel seul** : le script pose
  `LIBGL_ALWAYS_SOFTWARE=1`, `GALLIUM_DRIVER=llvmpipe` et `__EGL_VENDOR_LIBRARY_FILENAMES` (le fichier `50_mesa.json`), retire `DISPLAY` et
  `WAYLAND_DISPLAY` ; `GlBindingsRun` **refuse de démarrer** (sortie 2) sans les deux premières ou avec l'un des écrans, et **refuse de
  dessiner** (sortie 2) si `GL_RENDERER` ne commence pas par `llvmpipe` (essayé : l'une et l'autre refusées). Résultat : `llvmpipe (LLVM
  23.1.5, 256 bits)`, `4.6 (Core Profile) Mesa 26.3.1`, 233 extensions, `GL_KHR_debug` présente, aucune fonction manquante.
- **Corrections de revue (2026-12-13).** `glDraw*` et `glUseProgram` ne sont plus `critical` (voir §3.5) : 55 fonctions `critical`. `GlFunctions.glDebugMessageCallback` refuse un rappel non nul quand `criticalCalls` (test dans `GlFunctionsTest`) ; la javadoc de la classe dit qu'une table ne vaut que pour le contexte où elle a été chargée (adresses propres à chaque contexte sous WGL, §3.3) ; `GlBindgen.VERSION` = 2. `GlBindingsRun` exige `__EGL_VENDOR_LIBRARY_FILENAMES` ne nommant que des `*mesa*.json` et `EGL_VENDOR` contenant « Mesa » juste après `eglInitialize`, avant tout contexte (sortie 2).
- **Pour S5.8** : (1) `GlCaps` lit la version et les extensions avec les fonctions de base **avant** `linkOptional` ; (2) les tableaux
  des uniformes et les chaînes passent par des segments natifs (`GlScratch`) : la génération ne lie **pas** `critical(true)` (segments du
  tas), seulement `critical(false)` ; si la mesure de S5.8 veut les segments du tas, il faut un second marqueur dans la liste et un
  `GlBindgen.VERSION` de plus ; (3) `glGetString`, `glGetStringi` rendent un segment de taille 0 : `reinterpret(…)` avant `getString` ;
  (4) les noms C remplacent ceux de LWJGL (`glGetFloatv`, `glGetIntegerv`, `glGetProgramiv`, `glGetShaderiv`, `glGetNamed…ParameterNiv`,
  `glGetVertexArrayIndexed64iv`) ; (5) toute fonction ou constante de plus : une ligne dans `gl-subset.txt`, `tools/gl-bindings.sh`,
  commit de la liste et de la sortie ensemble ; (6) les fonctions de test (`glClear`, `glClearColor`, `glIsEnabled`…) sont dans la table
  de production (une instance les lie, quelques adresses de trop, sans coût) ; (7) `GlContextLoader` et `GlContextLoaderTest` ne sont
  pas touchés ; l'adresse d'une fonction `critical` ne doit jamais être celle d'un rappel Java.

### S5.0, la sonde (2026-12-13, aucun commit)

Copies de scratch des scripts (jamais commises) : `ui-reference.sh` d'ewol et `scene-check.sh` d'ege avec `-Dgale.window=sdl
-Dgale.backend=gl -Dgale.gl.samples=1`, `SDL_VIDEO_DRIVER=x11`, `SDL_VIDEO_ALLOW_SCREENSAVER=1`, `__GLX_VENDOR_LIBRARY_NAME=mesa`,
`__EGL_VENDOR_LIBRARY_FILENAMES` vers `50_mesa.json`, leur Xvfb à eux (`-displayfd`), llvmpipe, le pointeur garé en `1279 719`.

1. **ewol `ui-reference` : 24 scènes sur 24 à 0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`). La fenêtre SDL est prouvée par une exécution `INFO`
   (`Render backend 'gl' (OPENGL) in the window 'sdl'`, `video driver 'x11'`).
2. **ege `scene-check`** : `materials`, `skybox`, `postprocess`, `debug`, `widget`, `widgetoff` à 0 px ; le contrôle « `widgetoff`
   contre `widget` » passe comme le filet le définit (137 pixels différents, au plus 150 permis).
3. **`render-api-check.sh --window sdl`** (x11, Xvfb, llvmpipe) : réussi, mode API à 0 px sur les 10 cellules contre la première
   exécution AWT, deux exécutions égales.
4. **`offscreen` + EGL contre GLX** (la grille d'`ApiCheckRun`, llvmpipe vérifié, `LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe`) :
   **9 cellules sur 10 à 0 px ; la cellule 4 (mélange alpha) diffère de 2 368 px** (RVB seul, alpha égal, par exemple `800080` en GLX
   contre `e000e0` en EGL). Cause non cherchée. **Conséquence pour S5.2 : la grille de gale reste sur `x11` dans un Xvfb ; `offscreen`
   n'est pas un substitut à 0 px** (S5.8 peut chercher la cause : le pilote `offscreen` n'a pas la même gestion du mélange que GLX).
5. **Les 20 curseurs système et un curseur en couleur sous `x11`** : tous créés (`SdlParityRun x11`), les 30 formes de `Cursor` sont
   posées et SDL dit laquelle est affichée ; deux valeurs de `Cursor` qui vont sur le même curseur donnent le même objet (cache par
   curseur système ou par glyphe, pas par valeur).
6. **Source de SDL 3.4.20 pour les dépôts** (X11 et Wayland) : le texte déposé est coupé à chaque `\r\n` (un `DROP_TEXT` par ligne, les
   lignes vides perdues) ; une liste d'URI passe par `SDL_URIToLocal` (une URI qui n'est pas un fichier, un commentaire : aucun événement,
   mais `DROP_COMPLETE` vient) ; `XdndLeave` donne `DROP_COMPLETE` sans donnée ; `SDL_SendDrop` envoie `DROP_BEGIN` tout seul avant le
   premier événement d'une suite ; `FILE`, `TEXT` et `COMPLETE` portent la dernière position vue (`COMPLETE` la garde avant de la
   remettre à zéro) ; les chaînes sont temporaires (à copier tout de suite).
7. **Presse-papiers sous Xvfb** : `xclip` n'est pas installé ; voir S5.1 (Tk et un programme C sur SDL3 à la place).

### S5.1, la parité de la fenêtre SDL (2026-12-13, gale)

Commits (un sujet chacun) : curseurs ; dépôts ; pipette ; écrans et centrage à l'ouverture ; économiseur d'écran (`GaleApplication`) ;
économiseur d'écran (`Gale`, pour un `main` sans application) ; presse-papiers ; contrôle de la fin du processus ; documentation.
Contrôles : `tools/sdl-input-check.sh` (nouvelle section 4 : `SdlParityRun offscreen`, puis la même sur un bus de session privé),
`tools/sdl-x11-input-check.sh` (`SdlParityRun x11` sur le même Xvfb, avec un autre programme sur l'écran pour le presse-papiers).

- **Curseurs** : `SDL_CreateSystemCursor`, `SDL_CreateColorCursor`, `SDL_GetDefaultCursor`, `SDL_SetCursor`, `SDL_DestroyCursor`,
  `SDL_ShowCursor`, `SDL_HideCursor` ; `CursorImages` (les sept glyphes dessinés, déplacés d'`AwtCursors`) ; pendant la capture du
  pointeur la forme est gardée et remise au relâchement. Sous `offscreen` SDL ne sait pas créer de curseur système (DEBUG « not
  currently supported ») : le curseur par défaut reste. Tests : `SdlCursorsTest`, `CursorImagesTest`, `AwtCursorsTest`.
- **Dépôts** : `SdlDrop` (pur) traduit `DROP_BEGIN`/`POSITION`/`FILE`/`TEXT`/`COMPLETE` en `ENTER`, `OVER`, puis `DROP` (fichiers de
  préférence, sinon le texte joint par `\n`) ou `LEAVE` ; **écart avec AWT** : SDL ne dit le genre qu'au dépôt, le glissement en cours
  porte le nouveau `DropData.Kind.UNKNOWN` (`SOME_DATA`), ewol ne s'en sert pas (`payloadOf` rend null) ; `acceptExternalDrop` n'a pas
  d'effet (SDL n'a pas de réponse à la source). Position : pixels de la surface, origine en bas à gauche, comme les pointeurs. Pas de
  vrai XDND testé (S5.5, à la main) : `SdlParityRun` pousse les événements (`SDL_PushEvent`).
- **Pipette** (Q-S5-1) : le portail seul (`ChainedScreenPicker` d'un `PortalScreenPicker`) ; `canPickScreenColor` est vrai quand le bus de
  session est joignable au premier coup d'œil (**« offre » = bus, pas `PickColor`** : un portail absent ou sans cette méthode finit par
  `unsupported`, ce que ewol doit tolérer) ; aucun appel de SDL, n'importe quel fil. Contrôle : sans bus, pas d'offre ; sur un
  `dbus-daemon` privé sans portail, l'offre puis `unsupported`.
- **Écrans** : `SDL_GetDisplays`, `SDL_GetDisplayName`, `SDL_GetDisplayBounds`, `SDL_GetPrimaryDisplay`, `SDL_GetDisplayForWindow`,
  `SDL_ShowWindow`, `SDL_free` ; fenêtre créée `SDL_WINDOW_HIDDEN`, placée, montrée ; `monitors()` met l'écran principal en tête
  (**écart : `MonitorInfo` dit que l'indice 0 est le principal, SDL donne son propre ordre**), `setMonitor(i)` centre (`-1` : principal ;
  un écran inexistant : `WARN`, rien ne bouge) ; la densité d'écran n'est pas dans `MonitorInfo` (la densité est déjà lue par fenêtre).
  **Xvfb ne montre qu'un écran à SDL** : `+xinerama` n'en donne qu'un, deux `-screen` en donnent deux superposés en `0,0` (inutilisables) ;
  le contrôle à deux écrans prévu au §2.9 devient un seul écran (liste, centrage mesuré, `setMonitor` : `SdlParityRun x11`) et le
  multi-écran réel reste à la main (S5.5). Tests purs : `SdlMonitorsTest`.
- **Économiseur d'écran** : `SDL_EnableScreenSaver`, `SDL_DisableScreenSaver`, `SDL_ScreenSaverEnabled` ;
  `GaleApplication.setScreenSaverAllowed` (vrai par défaut) et, pour un `main` sans application (ewol fait la sienne dans `run`),
  `Gale.setScreenSaverAllowed`, porté par `WindowIdentity` pour un seul run ; `WindowConfig` a un composant de plus, `screenSaverAllowed`
  (l'ancien constructeur à 7 arguments le met à vrai). **dementia doit appeler `Gale.setScreenSaverAllowed(false)`** (une ligne dans
  `LaunchWindow.apply`) pour garder l'état d'aujourd'hui. Vérifié avec le hint de SDL à 0 puis à 1 pour que l'appel de la fenêtre,
  non le défaut de SDL, soit ce qu'on voit.
- **Presse-papiers** (Q-S5-2) : `ClipBoard` n'était qu'un tampon vide ; il garde maintenant le dernier texte de chaque tampon dans le
  processus et passe les deux externes à un `ClipboardBackend` que la fenêtre installe (`SdlClipboard`, sur le fil de la boucle ; un
  autre fil : `WARN` une fois, le processus répond). `get` lit le système à chaque appel. `SDL_SetClipboardText`/`GetClipboardText`,
  `SDL_SetPrimarySelectionText`/`GetPrimarySelectionText`. **Effet pour ewol** : `AppClipboard` et `TextField` lisent désormais le
  presse-papiers du système sous la fenêtre SDL ; la revue de S5.1 a demandé un changement de leur côté (voir §2.4 : `onEventClipboard`
  corrigé, `AppClipboard` sans copie propre). **Fait de SDL 3.4.20 (X11)** :
  deux clients SDL ne se voient pas toujours après qu'un des deux ait possédé le presse-papiers (la liste des cibles `TARGETS` renvoyée
  par le propriétaire SDL est alors réduite à `TARGETS` : `SDL_GetClipboardText` rend une chaîne vide) ; un client Tk ne montre pas le défaut ;
  le contrôle utilise donc Tk (`tools/x11-clipboard-owner.py`) pour posséder le presse-papiers de copier-coller et un petit programme
  SDL (`tools/sdl-clipboard.c`) pour la sélection primaire et pour lire. Sans `python3` + `tkinter` le contrôle le dit et saute ce sens.
  Risque réel de l'utilisateur : copier dans gale, copier ailleurs avec un programme SDL, coller dans gale rend `null` (SDL rend une
  chaîne vide : rien n'est collé), et plus, comme avant la revue, l'ancien texte du processus. Le pilote `offscreen` garde les deux tampons dans SDL même.
- **Fin du processus** : `Gale.run` rend le code et la JVM s'arrête seule quand ses fils s'arrêtent (`-Dparity.nohalt` dans la
  seconde exécution de `sdl-input-check.sh` : `main` rend sans `halt`, la JVM finit seule, sans le délai du script). Pour les éditeurs, c'est
  S5.4 (`tools/exit-check.sh` sur chacun). Titre et icône existaient déjà (`SDL_SetWindowTitle`, `SDL_SetWindowIcon`) : rien à changer.
- **Pour S5.2 et la suite** : la grille n'est pas à 0 px sous `offscreen` (cellule 4) ; le choix de pilote vidéo reste à SDL (Q-S5-4) ;
  le genre d'un dépôt est inconnu pendant le glissement ; `Backends.java` et le choix de fenêtre n'ont pas été touchés.

### S5.2, les contrôles GL de gale sans AWT (2026-12-13, gale)

`GlDeviceSmoke` et `RenderApiCheck` n'ouvrent plus de `JFrame` ni d'`AWTGLCanvas` : `SdlGlHarness` (source de test de `gale-gl`, même
paquet que `GlContextLoader`) ouvre une `SdlWindow` sous `OPENGL`, charge les fonctions de son contexte comme le fait le backend
(`GlContextLoader.load`), exécute le contrôle sur le fil de la boucle, contexte courant, puis la ferme ; un chien de garde arrête le processus
(`FAIL timeout`). `gl-device-check.sh` et `render-api-check.sh` donnent à SDL le pilote `x11` sur leur Xvfb, l'environnement de SDL (Mesa
seul, pas de bus de session ni de méthode de saisie, économiseur permis) et `-Dgale.gl.samples` (`GALE_GL_SAMPLES`, 1 par défaut : ce
qu'avait le canevas d'AWT sous Xvfb ; SDL en donne 4 là). `render-api-check.sh` : `--window sdl` par défaut pour le mode API ; `--window awt`
reste jusqu'à S5.6 (la grille, elle, est toujours dans SDL).
Mesures (llvmpipe) : `api.rgba` de la grille sous SDL, deux exécutions, deux passages du script : **md5 `8db4872b…` identique à celui du
passage AWT d'avant** (grille et mode API, 0 px) ; le mode API sous `--window awt` donne le même md5 ; `gl-device-check.sh` 31 PASS ;
`render-api-check.sh --backend vulkan` PASS. La grille reste sur `x11` : `offscreen` donne 2 368 px de plus (cellule 4, S5.0).

### S5.3, les filets sous SDL (2026-12-13, ewol, ege, eMapFactory, eMapFactoryZeroK, dementia ; scripts seuls)

Un commit par dépôt : `ui-reference.sh` (ewol), `scene-check.sh` (ege), `editor-reference.sh` (eMF, ZK : `REF_WINDOW` vaut `sdl` par défaut, `awt`
reste jusqu'à S5.6 ; `--backend vulkan` n'a pas de fenêtre : `headless`), `reference-images.sh`, `scene-bench.sh` et `k1smoke.sh` (dementia ;
`smoke.sh` jouait déjà `sdl` par défaut). Ils posent `-Dgale.window=sdl -Dgale.backend=gl -Dgale.gl.samples=1` (Xvfb donne 4 échantillons à SDL),
l'environnement de SDL (`SDL_VIDEO_DRIVER=x11`, Mesa seul, pas de bus de session) et, pour ewol, ege et les éditeurs le pointeur de X garé
(`xdotool mousemove`, sauf `reference-images.sh` et `scene-bench.sh` qui n'en ont pas besoin : 0 px sans).
Mesures (`REF_FUZZ=0 REF_MAX_PIXELS=0`, llvmpipe, Xvfb à soi) : **ewol 24 / 24, ege 6 / 6 (+ `widgetoff` contre `widget` : 137 px, au plus 150, comme
le filet le définit), eMapFactory 16 / 16, eMapFactoryZeroK 18 / 18, dementia `reference-images.sh` 9 / 9 et `scene-bench.sh` 5 / 5 : tous à 0 px**, aucune
référence touchée. La grille de gale (`render-api-check.sh`) est le S5.2. Pas rejoués ici : `lab-smoke.sh` d'eFlora, eArchi, eFauna (dépôts
non clonés pour ce lot) et les vues K1 de `k1smoke.sh` (à regarder à l'œil).

### S5.4, SDL3 devient la fenêtre par défaut d'OpenGL aussi (2026-12-13)

Faits et choix (interprétation du design, à relire) :
- `SdlWindowProvider.defaultFor(api)` vaut vrai pour Vulkan **et** OpenGL dès que SDL3 est installé et que sa vidéo démarre (`unavailable(api) == null`).
  `AwtWindowProvider.defaultFor` vaut faux pour toute API : AWT ne s'atteint plus que par `-Dgale.window=awt` (ou `--window=awt` de dementia) jusqu'à S5.6.
- Chaîne : Vulkan + SDL ; si cette fenêtre ne s'ouvre pas, OpenGL dans une **nouvelle** fenêtre SDL (`Selection.fallbackBackend`, `fallback` = le même
  fournisseur SDL) ; sans SDL3 (bibliothèque absente, pas de vidéo), aucune fenêtre par défaut n'existe pour aucune API : refus qui nomme la raison de SDL3
  (le design §2.8 final, appliqué dès S5.4 et non à S5.6). dementia sans SDL3 ne retombe donc plus sur AWT tout seul.
- Les deux `EMapFactory.main` et `LabApplication` (ege) ne fixent plus `gale.backend=gl` (décision Q-S5-3) : sous llvmpipe/lavapipe le défaut est OpenGL
  (le Vulkan par défaut est refusé car logiciel, WARN `not taken by default`), avec un GPU c'est Vulkan. Leurs scripts de filets gardent `-Dgale.backend=gl`.
- Sortie propre sans le `System.exit` d'AWT (xvfb à soi, fenêtre fermée par le message `WM_DELETE_WINDOW`, que `tools/x11-close.c` envoie (script `tools/exit-check.sh`, voir la revue plus bas) : sur un Xvfb
  sans gestionnaire de fenêtres `xdotool windowquit` ne fait rien et `windowclose` détruit la fenêtre sans prévenir SDL) : eMapFactory, eMapFactoryZeroK et
  les labos d'ege (eFlora, eArchi, eFauna ; au départ par `dementia --lab=weapon`) **se terminent seuls, code 0, sans exception**, au défaut, avec `-Dgale.backend=vulkan -Dgale.vk.device=cpu` et
  avec `-Dgale.backend=gl`.
- Tests : `BackendsTest` (49), `SdlWindowProviderTest`, `WindowContextFallbackTest`, `BackendsModulesTest` ; suite complète de gale : 578 + 217 + 167 + 139 tests, 0 échec.

### Corrections de la revue de S5.2 à S5.4 et de la garde GPU (2026-12-14)

- **Labos** : `ege/tools/lab-smoke.sh` (et ses trois enveloppes, eFlora, eArchi, eFauna) pose `VK_DRIVER_FILES` (lavapipe), `VK_LOADER_LAYERS_DISABLE=~implicit~`,
  l'environnement de S5.3 (`SDL_VIDEO_DRIVER=x11`, adresse D-Bus à soi, `-Dgale.gl.samples=1`) : depuis ege 25bbdf4 le labo ne fixe plus `gl` et sondait
  tous les pilotes Vulkan installés ; sous ce script il dessine maintenant OpenGL dans SDL sur llvmpipe. La garde GPU (surefire + `GpuGuardTest`) couvre aussi
  les modules `lab` d'eFlora, eArchi, eFauna (11 dépôts) et exclut de l'environnement des tests `VK_ADD_DRIVER_FILES`, `VK_ICD_FILENAMES`, `VK_INSTANCE_LAYERS`
  et `VK_LOADER_LAYERS_ENABLE` (`excludedEnvironmentVariables`), ce que `GpuGuardTest` vérifie.
- **Refus sans SDL3** : quand aucun backend qui dessine n'a de fenêtre par défaut (SDL3 inutilisable, AWT jamais par défaut), `Backends` donne un message
  unique qui nomme les backends, la raison de SDL3 et la sortie jusqu'à S5.6 (`-Dgale.window=awt -Dgale.backend=gl`), au lieu du refus de Vulkan seul qui
  proposait `headless`. `vk-fallback-check.sh` : A4, C et E attendent GL dans SDL quand SDL3 est là, ce refus sinon (comme A2 et A3).
- **Sortie propre rejouable** : `tools/exit-check.sh CLASSPATH MAIN` (Xvfb à soi, lavapipe et llvmpipe forcés, fermeture par `x11-close`, exige l'arrêt seul, code 0,
  aucune exception, un périphérique logiciel dans le journal). `tools/x11-close.c` prend l'écran en argument obligatoire (jamais `$DISPLAY`) et refuse un écran dont
  la racine porte `_NET_SUPPORTING_WM_CHECK` (un gestionnaire de fenêtres : ce n'est pas un Xvfb nu). Rejoué : eMapFactory, eMapFactoryZeroK et les labos d'eFlora,
  eArchi, eFauna, au défaut, en `-Dgale.backend=gl` et en `-Dgale.backend=vulkan -Dgale.vk.device=cpu` : 15 / 15, code 0.
- `WindowContextFallbackTest` couvre le cas de S5.4 où le repli est le même fournisseur SDL (Vulkan qui ne s'ouvre pas, OpenGL dans une nouvelle fenêtre SDL).

### S5.6 : suppression de la fenêtre AWT (2026-12-14, branche `s5.6-awt-removal`, hors develop)

Faite sur la branche `s5.6-awt-removal` de chaque dépôt touché (gale, dementia, ewol, ege, eMapFactory, eMapFactoryZeroK), **pas sur develop** : l'essai à la
main de S5.5 n'est pas fait ; fusion en avance rapide quand l'utilisatrice l'aura fait.

- **Supprimé (gale)** : `window/awt` (14 fichiers) et ses 8 tests, `GlAwtSurface`, `GlAwtSurfaceFactory`, `GlSwapInterval` (+ test), la ligne `awt` des services
  (`WindowBackendProvider`, `AwtSurfaceFactory`), `lwjgl3-awt` et `lwjgl-jawt` des poms de `gale-gl`. `-Dgale.window=awt` : `GaleStartException` dont le message
  nomme SDL3 et `-Dgale.backend=gl` (`Backends.AWT_REMOVED`) ; `setPreferredWindow("awt")` donne le `WARN` des noms inconnus. Le repli de fenêtre de S1.7
  (`Pick.fallback`) est supprimé ; `fallbackBackend` (OpenGL dans une nouvelle fenêtre SDL3 quand celle de Vulkan ne s'ouvre pas) reste. Les tests de
  `Backends` utilisent une fenêtre factice `glonly` à la place d'`AwtWindowProvider`. `SystemProbe` ne regarde plus `XToolkit`.
- **Cliquet** `AwtWindowRatchetTest` (gale) : aucun source de `src/main` des quatre modules (`gale`, `gale-null`, `gale-vk`, `gale-gl`) ne nomme `javax.swing`,
  `java.awt.{event,dnd,datatransfer,im}`, ni `java.awt.{Frame, Window, Dialog, Component, Container, Canvas, Robot, Toolkit, EventQueue, KeyboardFocusManager,
  GraphicsEnvironment, GraphicsDevice, MouseInfo, Cursor}` ; l'imagerie (`java.awt.image`, `geom`, `Graphics2D`, `Color`, `RenderingHints`, `BasicStroke`,
  `Rectangle`) reste permise. Il vérifie aussi que `window/awt`, son fichier de services et `GlAwtSurface` restent absents.
- **dementia** : `--window=awt` et `-Dgale.window=awt` refusés (sortie 2, même message) ; `--window=sdl` seul reste ; `releaseFocusTraversalKeys`, `DementiaTest`
  (AWT seul), la source « AWT input locale » de `KeyboardLayoutDetector`, `--add-opens java.desktop/sun.awt.X11` (lanceur, `play.sh`, `smoke.sh`,
  `reference-images.sh`, `scene-bench.sh`, `launcher-test.sh`) et `lwjgl3-awt` de `licenses.txt` supprimés ; `CrashReport.windowHint` conseille SDL3 et
  `--backend=gl`. Scripts : `smoke.sh` (`awt` refusé), `smoke-inputs.sh` (`sdl` seul ; `awt` et `both` refusés), `dist-smoke.sh` (plus de passe `awt`),
  `reference-images.sh` (`REF_WINDOW=awt` refusé). eMapFactory et ZeroK : `editor-reference.sh` refuse `REF_WINDOW=awt` / `--window awt`. ewol : plus d'`--add-opens`
  dans `showcase.sh`, docs.
- **Reste pour S5.8** : LWJGL (`GlContextLoader`, `GlContextLoaderTest`, les liaisons `org.lwjgl.*`) est toujours là ; `ModuleBoundary.LWJGL` ne liste plus que
  `org.lwjgl.system.Library` et `org.lwjgl.opengl.GL`. L'éprouvette de couleur n'a plus que le portail (plus de `Robot`). Plus aucune `--add-opens` n'est utile.
- **Vérifié sur la branche** (dépôts construits contre le gale de la branche, dépôt Maven privé, `lourd`, lavapipe et llvmpipe seuls) : suites complètes gale
  (526 + 218 + 167 + 139 tests), ewol 2094, ege 360, eMapRender 100, loader3d 57, eMapFactory 69, eMapFactoryZeroK 60, eFlora 636, eArchi 517, eFauna 22,
  dementia 3683, 0 échec ; filets de pixels à 0 pixel : ewol `ui-reference` 24/24, ege `scene-check` (6 scènes), éditeurs 16/16 et 18/18, dementia
  `reference-images` 9/9 et `scene-bench` ; gale `render-api-check`, `gl-device-check`, `sdl-input-check`, `sdl-x11-input-check`, `vk-fallback-check` ;
  `exit-check.sh` des deux éditeurs et des trois labos, au défaut, en `gl` et en `vulkan` (cpu) : 15/15, code 0 ; `lab-smoke.sh` des trois labos : code 0 ;
  dementia `--window=awt` : sortie 2 avec le message.

### S5.8 : `gale-gl` en FFM, plus aucun LWJGL (2026-12-14, branche `s5.8-gl-ffm` de gale, issue de `s5.6-awt-removal`, hors develop)

Commits (gale, 8, plus les fusions de develop et de `s5.6-awt-removal`) : `GlApi`, `GlCaps`, `GlScratch` ; l'écrivain d'états ; les programmes ; les objets,
passes et transferts ; suppression de LWJGL ; `GlDrawCost` ; documentation (2). Aucun autre dépôt touché (le paquet est S5.10).

- **Ce qui remplace LWJGL.** `GL.create` / `GlContextLoader` (global à la JVM) : `GlDevice` charge **sa** table `GlFunctions` par `GlContextSurface.procAddress`
  (`SDL_GL_GetProcAddress`) à sa création ; plus d'état global à défaire à la fermeture de la fenêtre. `GlCaps` (enregistrement, `Source`, `parseVersion`,
  `describe()`) lit la version et les extensions avec les fonctions de base **avant** `linkOptional` ; un contexte plus ancien que 4.5, ou à qui manque une
  fonction de base, est refusé avec `describe()` dans le message (`GlBackendProvider` ajoute « gale needs OpenGL 4.5 and 32 texture units »). `GlApi` : les
  fonctions, `GlScratch` (64 Ko, allocateur à marques, comme `VkScratch`) et les petits lecteurs (`integer`, `floats`, `string`, `programi`, journaux, `create*` /
  `delete*`, `objectLabel`, `pushDebugGroup`). `MemoryStack` / `BufferUtils` : le scratch, ou une `Arena` confinée pour une source de shader ou un tableau variable ;
  `GlWriter` n'est plus un singleton mais un objet du périphérique (`GlDevice.writer()`) ; les pointeurs sont des `MemorySegment` natifs (`GlDevice.withNative`
  recopie un tas), `glGetString` rend un segment de taille 0 (`reinterpret` avant `getString`), les décalages de `glDrawElements` sont `MemorySegment.ofAddress`,
  les fences sont des adresses (`GlFences`). Constantes : `GLnn.GL_X` devient `Gl.GL_X`. Un seul ajout à `tools/gl-subset.txt` : `GL_INFO_LOG_LENGTH`
  (`gl-bindings.sh` : 130 prototypes, 12 types, 209 constantes vérifiés par `cc`).
- **Supprimé.** `GlContextLoader` et `GlContextLoaderTest` (9 tests de l'état global), les dépendances `lwjgl` et `lwjgl-opengl`, les profils et propriétés de natifs de
  `gale-gl/pom.xml`, `-Dorg.lwjgl.opengl.explicitInit` (jamais plus posé ; `RUNTIME.md`). Les classes de gale ne nomment plus `org.lwjgl` ; le jar de `gale-gl` n'en contient
  aucune entrée.
- **Cliquets.** `RenderApiLwjglRatchetTest` (4 tests) : aucun `org.lwjgl` dans les sources de `src/main` et de `src/test` des quatre modules, aucun groupe, artefact ni
  propriété `lwjgl` dans leurs poms, aucune classe compilée de `target/classes` qui le nomme (il vérifie par un essai à vide qu'il attrape `// org.lwjgl.opengl.GL11`) ; les
  fichiers permis à le nommer sont lui-même, `ModuleBoundary` et `BackendSeamRatchetTest`. `ModuleBoundary.LWJGL` ne sert plus qu'à affirmer l'absence (et `LWJGL_NATIVES`) :
  `GaleGlBoundaryTest.lwjglIsGone`, `noNativeOfLwjglComesWithIt`, et les trois autres tests de module. La classe de test des modules en aval n'a plus aucun jar `lwjgl` (classpath des
  éditeurs et des labos vérifiés).
- **`GlDrawCost`** (sources de test de `gale-gl`, dernière étape de `gl-device-check.sh` ; `GALE_DRAW_COST=0` la passe). Trois modes : `ns` (20 000 dessins d'une passe sur un
  périphérique aux appels courts critiques et sur un autre qui ne l'est pas, alternés, 3 tours de chauffe, médiane de 9 tours ; puis `glDrawArrays` et `glUseProgram` bruts en
  poignée ordinaire et en poignée critique), `ttsp-normal` et `ttsp-critical` (5 s de `glDrawArrays` bruts pendant qu'un fil réclame un point de sûreté chaque milliseconde ;
  durée de chaque appel, et temps d'arrivée au point de sûreté lu dans `-Xlog:safepoint`). Un périphérique se construit avec ou sans appels critiques :
  `GlDevice(provider, cache, criticalCalls)`, `-Dgale.gl.critical=true` (le défaut est faux depuis la revue, voir §3.5). Mesures sur ce poste, llvmpipe, machine partagée donc bruyante (la 1re ligne est la base LWJGL du
  commit de S5.6, le même banc par `GlDevice(cache)`, 3 passes d'un même script) :
  - passe de l'API, ns par dessin (ordinaire, puis critique entre parenthèses ; LWJGL : le même banc sur le commit de S5.6, ses deux colonnes sont deux périphériques ordinaires,
    donc le bruit) : LWJGL 952 (943) | 658 (666) | 753 (770) ; FFM 927 (926) | 646 (602) | 2921 (1790, machine chargée) | 1274 (1175) ; FFM n'est pas plus lent que LWJGL
    et les appels courts critiques ne donnent que 0 à 8 % d'un dessin, dans le bruit des deux colonnes LWJGL ;
  - `glDrawArrays` brut : 891 ns ordinaire, 901 critique | 806, 783 | 2543, 2533 | 1220, 1050 ; `glUseProgram` : 179, 164 | 158, 154 | 311, 375 | 283, 247 ns ;
  - temps d'arrivée au point de sûreté pendant les dessins : moyenne 48 µs (ordinaire) contre 72 µs (critique) | 57 contre 95 | 84 contre 227 | 56 contre 59 ; maximum 21 à 40 ms dans les deux
    cas (le fil attend le pilote, le fil de dessin de llvmpipe ou le planificateur) ; **plus de 100 µs : 94 fois contre 204** (1re mesure).
  **Décision : `glDraw*` et `glUseProgram` ne sont pas critiques.** Le gain n'est pas distinguable du bruit (au mieux 15 % d'un dessin de 1 µs, soit 150 ns, en une mesure sur
  quatre, et le contraire en une autre) alors que le temps d'arrivée au point de sûreté est le même ou pire, et que les dessins de llvmpipe attendent jusqu'à des dizaines de
  millisecondes : un appel critique y tiendrait un ramasse-miettes en attente. Aucun marqueur ajouté à `gl-subset.txt` (les liaisons sont inchangées, `GlBindgenTest` aussi).
  Le jugement sur le GPU réel reste à S5.11 : relancer `GlDrawCost` sur la Radeon, où un dessin est court.
  **Revue : le défaut devient « non critique ».** Ces mesures sont celles de llvmpipe, sans `glthread` : sur radeonsi un appel d'état marshalé peut bloquer quand le lot est plein,
  derrière des dessins qui compilent (§3.5). `-Dgale.gl.critical` vaut `false` par défaut, `true` allume la table critique. `GlDrawCost` mesure aussi des appels d'état bruts
  (`glEnable`, `glBindTextureUnit`) en poignée ordinaire et critique.
  **Tâche de S5.11** : lancer `GlDrawCost` (`ns`, `ttsp-normal`, `ttsp-critical`) sur la Radeon, les appels d'état critiques contre ordinaires avec le temps d'arrivée au point de
  sûreté, puis décider du défaut.
  **Mesure S5.11 sur la Radeon (2026-12-15)** : Radeon 780M, `radeonsi, phoenix, ACO`, Mesa 26.3.1, session X11 (XWayland), `glthread` au défaut de Mesa (aucune variable posée), charge 2,7, deux passes de 6 lancers.
  Passe de l'API (20 000 dessins) : états ordinaires 61,4 / 60,5 / 64,4 / 65,7 ns, critiques 61,8 / 63,1 / 63,7 / 62,8 ns par dessin (aucun gain). `glDrawArrays` brut 31 à 35 ns contre 29 à 36 ns ; `glUseProgram` 43 à 44 ns contre 47 ns ;
  `glEnable`/`glDisable` brut 21 à 24 ns contre 10 à 18 ns (seul gain, 4 à 11 ns par appel, sous le bruit d'un dessin). Temps d'arrivée au point de sûreté, ordinaire contre critique : moyenne 34 à 47 µs contre 53 à 67 µs, maximum 1,7 à 2,4 ms des deux côtés ;
  durée d'appel de `glDrawArrays` p99,9 510 à 550 ns, maximum 0,1 ms (une fois 0,67 ms) dans tous les cas : aucun blocage ni dérive du point de sûreté avec `glthread`. **Décision : `-Dgale.gl.critical` reste `false`** (le gain ne dépasse pas le bruit).
- **Mesure avant/après de l'image** (`render-api-check`, `gl-device-check`) : mêmes pixels qu'avant, md5 de `api.rgba` et `api-mode.rgba` `8db4872b1b4b0e3dbbf1c94e066adfb6`
  à chaque commit.
- **Vérifié sur la branche fusionnée avec develop et `s5.6-awt-removal`** (lourd, dépôt Maven privé, llvmpipe et lavapipe seuls ; les autres dépôts à leur branche `s5.6-awt-removal`
  ou à develop, sans changement) : suites de gale 528 (4 ignorés) + 218 + 167 + 139, 0 échec ; `gl-bindings-check`, `vk-fallback-check`, `sdl-input-check`, `sdl-x11-input-check
  --backend gl`, `gl-device-check` (31 PASS), `render-api-check` GL et `--backend vulkan` : sortie 0 ; ewol 2096 tests (3 échecs de minuterie, `CarouselTest` x2 et `FolderTreeTest`, sous charge
  de la machine ; verts en les relançant seuls), ege, eMapRender, loader3d, eMapFactory, eMapFactoryZeroK : 0 échec ; filets à 0 pixel : ewol `ui-reference` 24/24, ege `scene-check` (6 scènes),
  éditeurs 16/16 et 18/18 ; `exit-check.sh` des deux éditeurs et des trois labos, au défaut, en `gl` et en `vulkan` (cpu) : 15/15 ; `lab-smoke.sh` des trois labos ; dementia 3690 tests, 0 échec ; `reference-images` GL 9/9 et `scene-bench` (5) à 0 pixel (`REF_FUZZ=0 REF_MAX_PIXELS=0`) ; `smoke.sh range --backend=gl` : code 0. Aucun nom de GPU réel (RADV, radeonsi, NVIDIA) dans les journaux : llvmpipe et lavapipe seuls.
- **Pour S5.9** : le périphérique crée sa table avec `GlDevice.criticalCallsAllowed()` ; un rappel de débogage veut `criticalCalls=false` pour **toute** la table de ce contexte
  (`glDebugMessageCallback` d'une table critique lève). `GlApi.objectLabel` et `pushDebugGroup` existent déjà (`KHR_debug`, coupés à 8192 octets). Aucun rappel de débogage LWJGL n'existait.
- **Pour S5.10** : plus aucun jar `lwjgl*` dans le classpath d'une application (vérifié pour les éditeurs et les labos) ; dementia garde à nettoyer ses natifs LWJGL, `-Dorg.lwjgl.librarypath`, la
  ligne `smoke.sh:69` sur `explicitInit`, la mention LWJGL de son `pom.xml:67`, `licenses.txt`, `jdk.unsupported` si `jdeps` le permet ; `ewol` `Widget.java:1140` filtre encore le préfixe
  de classe `org.lwjgl.` (sans effet) ; les poms d'`ewol`/`ege`/éditeurs ont un commentaire « OpenGL (LWJGL) ».

### S5.9 : le débogage GL (2026-12-14, branche `s5.9-gl-debug` de gale, issue de `s5.8-gl-ffm`, hors develop)

Commits (gale, 5) : le contexte de débogage de la fenêtre SDL ; `GlDebugOutput` et son branchement dans `GlDevice` ; le contrôle de `gl-device-check.sh` et son essai négatif ; documentation (2). Aucun autre dépôt touché.

- **Comment le drapeau arrive au contexte.** `SdlWindow.glAttributes` pose `SDL_GL_CONTEXT_FLAGS` (`Sdl.GL_CONTEXT_FLAGS` = 19) à `SDL_GL_CONTEXT_DEBUG_FLAG` (1) sous `DebugSetting.enabled()`, avant `SDL_GL_CreateContext`, avec les autres attributs (`SdlWindow.glContextFlags`, pur, testé ; les deux constantes sont dans `SdlConstantsCheck`, vérifiées contre `SDL_video.h`). La fenêtre ne nomme rien de `render.gl` : `GlDevice` voit le contexte par `GL_CONTEXT_FLAGS` et la ligne `SDL OpenGL context: ...` finit par `debug context`. Sans `gale.debug` le drapeau vaut 0 : le contexte demandé est celui d'avant (ewol 24/24 et dementia 9/9 à 0 pixel, `api.rgba` et `api-mode.rgba` toujours `8db4872b1b4b0e3dbbf1c94e066adfb6`).
- **`GlDebugOutput`** (`render.gl`, public, une instance par appareil sous `gale.debug`) : `glEnable(GL_DEBUG_OUTPUT)` et `GL_DEBUG_OUTPUT_SYNCHRONOUS`, puis `glDebugMessageCallback` sur un `Linker.upcallStub` d'une arène `Arena.ofShared()` de l'appareil. Retirer le rappel (`NULL`) puis fermer l'arène se fait à la fermeture de l'appareil, **après** les suppressions différées ; si le contexte est vivant mais que le fil n'est pas celui du rendu, le rappel ne peut pas être retiré : l'arène reste ouverte (quelques octets) plutôt que de laisser au pilote un pointeur mort ; contexte perdu (`abandon`) : l'arène **n'est jamais fermée** (le contexte peut vivre encore, rappel posé, jusqu'à `SDL_GL_DestroyContext` : un message du pilote sauterait dans une mémoire libérée) ; elle ne se ferme que si le rappel a été remis à `NULL` sur le fil de rendu, contexte courant, et seulement s'il était encore le nôtre (`glGetPointerv`). **Un rappel par contexte** : un second appareil sur un contexte qui a déjà un rappel (le nôtre ou un autre) n'en pose pas et le dit au niveau INFO ; ses messages vont au premier, et s'arrêtent avec lui. Une table `criticalCalls` demandée sur un contexte qui a déjà un rappel retombe en appels ordinaires (WARN).
- **Sûreté de l'upcall.** Le corps entier est dans `try { ... } catch (Throwable)` (le journal d'erreur de la panne est lui-même protégé) ; **le compte de la gravité passe d'abord** et ne peut pas échouer, le texte vient après (lu avec sa longueur, ou jusqu'au zéro, à 4096 octets au plus ; un pointeur nul donne un texte vide). Test `GlDebugOutputTest` : le pilote est joué par un appel descendant sur le stub lui-même, un message dont la mémoire est déjà libérée n'échappe pas et se compte. Même règle que `VkDebugMessenger`.
- **Comptes et journal.** `highCount`, `mediumCount`, `lowCount`, `notificationCount`, `errorCount` (type erreur, quelle que soit la gravité), `problems()` (1024 derniers, haute, moyenne, basse), `notes()` (64), `summary()` ; une ligne `OpenGL debug output: N high, ...` à la fermeture de l'appareil. Haute : `error` avec la pile Java de l'appel (le rappel est synchrone, sur le fil de l'appel fautif) ; moyenne : `warn` avec la pile ; basse : `debug` ; notification : `trace`. **Limite** : un message (source, type, id) est journalisé 3 fois, puis seulement compté (4096 messages suivis au plus). Le texte du pilote reçoit à la suite les groupes de débogage ouverts (`GlFrame.pushDebugGroup` / `popDebugGroup`, comme Vulkan) et, pour un objet nommé **par son numéro** dans le texte (`program 3`, `texture 7`, `buffer 2`...), son étiquette : `GL_INVALID_OPERATION in glUseProgram(program 1 not linked) [program 1 = "provoked program"]`. Mesa dit le numéro pour certains appels (programme, framebuffer) et pas pour d'autres (`glNamedBufferSubData(offset 0 + size 64 > buffer size 16)` ne nomme pas le tampon) : le nom de l'objet n'est donné que quand le pilote le désigne ; une étiquette est celle du dernier `glObjectLabel` pour ce numéro (un numéro réutilisé après une suppression garde la dernière étiquette posée).
- **Table non critique.** `GlDevice(provider, cache)` fait sa table avec `criticalCallsAllowed() && !DebugSetting.enabled()` : sous `gale.debug`, `-Dgale.gl.critical=true` est ignoré. Le constructeur à trois paramètres avec `criticalCalls=true` sous `gale.debug` ne pose aucun rappel (il le journalise) ; la garde de `GlFunctions.glDebugMessageCallback` (table critique : `IllegalStateException`) est inchangée.
- **Un seul rappel par contexte.** Premier essai : chaque appareil posait son rappel et le retirait à sa fermeture ; `GlDeviceSmoke` fait deux appareils de plus sur le contexte du premier (les essais « fresh »), dont la fermeture effaçait le rappel du premier : l'étape négative ne voyait plus rien (0 message, c'est elle qui l'a montré). Désormais `glGetPointerv(GL_DEBUG_CALLBACK_FUNCTION)` : un appareil qui trouve un rappel déjà posé n'en pose pas (son `debugOutput()` est `null`) et les messages vont au premier, qui les compte tous.
- **Liste** (`tools/gl-subset.txt`, régénérée par `gl-bindings.sh`, 131 prototypes, 228 constantes) : `glGetPointerv` et 19 constantes (sources et types des messages, `GL_DONT_CARE`, identifiants `GL_VERTEX_ARRAY`, `GL_SAMPLER`, `GL_SHADER`, trois erreurs) ; `glDebugMessageCallback` et `glDebugMessageControl` y étaient déjà (S5.7).
- **Filets.** `gl-device-check.sh` (34 PASS) : sous `gale.debug` la fenêtre a un contexte de débogage ; l'étape « debug output: 0 error, 0 high and 0 medium-severity message over all the scenes above » (0 haute, 0 moyenne, 0 basse, 2 notifications sur les scènes de `GlDeviceSmoke`, `TransferScenarios` et `InterruptScenarios` comprises) ; l'étape « an invalid call is reported » (un programme jamais lié, utilisé : une seule fois, `HIGH`, avec `glUseProgram` et `"provoked program"`) ; puis l'essai négatif (`-Dgale.glcheck.provoke=true`, une erreur cachée dans les scènes : sortie 1, **un seul** `FAIL`, celui du zéro). `GlDebugOutputTest` (7), `SdlWindowGlContextFlagsTest` (2).
- **Vérifié** (lourd, dépôt Maven privé, llvmpipe et lavapipe seuls) : suites de gale 530 (4 ignorés) + 222 + 167 + 154, 0 échec ; `gl-bindings-check`, `render-api-check` (GL) : sortie 0 ; ewol `ui-reference` 24/24 et dementia `reference-images` 9/9 à 0 pixel, **sans** `gale.debug` et **avec** (les deux scripts effacent `JAVA_TOOL_OPTIONS` : l'essai sous débogage ajoute `-Dgale.debug=true` à leur ligne de la JVM, sans commit) ; dementia sous débogage : 18 appareils, chacun `0 high, 0 medium, 0 low, 0 notifications, 0 errors` ; `smoke.sh --backend=gl` (`SMOKE_GALE_OPTS=-Dgale.debug=true`, menu, champ de tir, tir, arrêt par l'API) : code 0, 0 message ; ewol sous débogage : aucune ligne `OpenGL:` d'avertissement ni d'erreur (son journal est au niveau WARN : la ligne de bilan, INFO, n'y est pas) ; `exit-check.sh` de l'éditeur eMapFactory au défaut, en `gl`, en `gl` avec `gale.debug` (4 échantillons, bilan `0 high, ...`, le rappel retiré avant la fermeture du contexte) et en `vulkan` (cpu) : 4/4. Aucune erreur GL réelle révélée dans le jeu ni dans ewol. Aucun nom de GPU réel (RADV, radeonsi, NVIDIA) dans les journaux : llvmpipe et lavapipe seuls (« Radeon 780M Graphics » n'y figure que comme nom du processeur, ligne `System:`).
- **Pour S5.11 (la Radeon)** : radeonsi et NVIDIA envoient bien plus de notifications et d'avertissements de performance que llvmpipe (rien ici : 2 notifications) ; elles sont comptées, jamais journalisées plus de 3 fois par message, au niveau `trace` ; l'étape de zéro de `gl-device-check.sh` n'exige que 0 erreur, 0 haute et 0 moyenne, et ne tourne que sur llvmpipe. `-Dgale.debug=true` sur la Radeon coûte la synchronisation du rappel synchrone : pour déboguer, pas pour mesurer.
