# Lot S1 : le jeu dans la fenêtre SDL3, avec les entrées de SDL3

Date : 2026-12-06. Document de conception, à relire **avant tout code**. Il donne au jeu la fenêtre SDL3 que R6.7 a laissée
minimale (surface, boucle, taille, fermeture) : les entrées, la capture du pointeur, la saisie de texte, le plein écran, les écrans,
et un contexte OpenGL dans la même fenêtre. Ce que les autres textes décident n'est pas rediscuté : SDL3 plutôt que GLFW (D7,
`RENDER_BACKENDS.md` §4), SDL3 par FFM et sans LWJGL dans `window.sdl` (D6, `BackendSeamRatchetTest`), les éditeurs en AWT + GL
(`RENDER_VULKAN.md` §7), S1 avant R6bis et en parallèle de R4 (`RENDER_VULKAN.md` §7, V5), ce que R4 attend de S1
(`RENDER_R4_GAME.md` §4.3). Les chemins `Fichier.java:ligne` renvoient à `develop` au 2026-12-06 : gale `840886a`, ewol `c7e4df0`,
ege `57b882f`, dementia `0ce07898` ; les éditeurs, à la copie partagée (gale `053a93d` sous eux). SDL3 lu : 3.4.20 (paquet du poste).

## 0. En bref

- **Oui, sans changer ewol ni dementia.** Les événements de SDL3 se traduisent dans l'API d'entrée de gale telle qu'elle est
  (`WindowListener.pointer` / `keyboard`, `KeySpecial`, identifiants de boutons, signes du mouvement relatif), à condition de
  reproduire **à l'identique** ce que fait `AwtWindow` : caractère de la disposition (pas le *keycode* de l'événement), relâchement
  avec le caractère de l'appui, répétition en appuis marqués (jamais de relâchement, depuis le 2026-12-06), molette en 4 / 5, `(-dx, +dy)` sous capture. Ce contrat devient
  une classe pure, testée sans SDL.
- **La saisie de texte est déjà demandée par ewol** : `TextField` et `TextArea` appellent `keyboardShow()` / `keyboardHide()` à la
  prise et à la perte du focus (`TextField.java:748`, `:756`, `TextArea.java:680`, `:688`), que gale journalise sans rien faire
  (`GaleContext.java:406`, `:419`). La fenêtre SDL en fait `SDL_StartTextInput` / `SDL_StopTextInput` : touches mortes et méthodes
  de saisie dans les champs, sans toucher ewol. Hors d'un champ, rien ne change (le jeu reçoit ses touches comme sous AWT).
- **GL dans la fenêtre SDL : recommandé, dans S1** (Q-S1-1). C'est ce qui permet de **jouer dans la fenêtre SDL dès maintenant** :
  sous Vulkan le jeu ne tourne pas avant la fin de R4 (la façade lève). Avec un contexte `SDL_GL_*`, `smoke.sh` éprouve les entrées
  de S1 sur le vrai jeu sous Xvfb + llvmpipe, en parallèle de R4.5, et le jeu quitte Swing, l'EDT, lwjgl3-awt et lwjgl-jawt.
  LWJGL reste dans `render.gl` (les fonctions GL, nourries par `SDL_GL_GetProcAddress`) : « aucun `org.lwjgl` hors du backend GL de
  gale » est tenu pour la fenêtre ; « aucun LWJGL du tout » demande des liaisons GL en FFM, un autre lot (§2.9).
- **GLFW n'existe plus nulle part** : gale n'en dépend pas (`CLAUDE.md` de gale : « no glfw »), la fenêtre GL du jeu est AWT
  (`AWTGLCanvas`). « Quitter GLFW » veut dire ici quitter AWT.
- **Tests** : la traduction en tests purs (`mvn test`) ; la lecture des structures de SDL par des événements poussés dans le pilote
  `offscreen` (sans X) ; le vrai chemin (disposition AZERTY, touches mortes, souris relative) sous **Xvfb avec le pilote x11 de SDL et
  `xdotool`**, que `smoke.sh` utilise déjà : à prouver par une sonde (S1.0) ; jamais un vrai GPU (lavapipe, llvmpipe).
- **Sous-lots** S1.0 à S1.7 (§4) ; S1.0 à S1.4 ne touchent que gale et avancent en parallèle de R4.5. **Questions** Q-S1-1 à Q-S1-4
  (§6).

## 1. Inventaire

### 1.1 Le chemin d'une entrée aujourd'hui

Fenêtre (`AwtWindow`, fil de l'EDT) → `WindowListener.pointer` / `keyboard` → `WindowContext.Events` (`WindowContext.java:237`,
`:243`) → `GaleContext.operatingSystemSetInput` / `operatingSystemsetKeyboard` (`GaleContext.java:825`, `:851`) → copie du
`KeySpecial` et `postActionAsync`, qui va dans la file du fil GUI (`requestSynchronousProcessing = true`, `:89`, `:1029`) →
`FrameDriver.processEvents()` de la boucle → `GaleApplication.onPointer` / `onKeyboard` → `EwolContext.onPointer:544` /
`onKeyboard:404`. Les entrées sont donc traitées **sur le fil de la boucle**, avant le dessin du même tour : sous AWT l'EDT, sous SDL
le fil de `Gale.run`. Le fil `GaleAsync` (`PeriodicThread`, 100 ms) ne porte que `onPeriod`.

### 1.2 Le contrat que la fenêtre AWT tient (et que SDL doit tenir)

| Sujet | Ce que fait `AwtWindow` | Qui s'en sert |
|---|---|---|
| Position | pixels de la surface, origine **en bas à gauche** : `(x, hauteur - y)` (`AwtWindow.java:546`, `:599`) | ewol (y vers le haut), ege, éditeurs |
| Boutons | 1 gauche, 2 milieu, 3 droit (numéros d'AWT) ; 0 = survol, jamais d'appui (`InputManager.java:378` d'ewol) | dementia : 1 tir, 3 visée (`KeyBindings.java:135-136`) ; ege, éditeurs : 2 et 3 en glisser |
| Molette | un **appui + relâchement par cran** : rotation < 0 (vers l'avant) → **5**, rotation > 0 → **4** (`:622-632`) | ewol défile au relâchement (`ScrollableWidget`, 5 = vers le haut) ; dementia : 4 arme suivante, 5 précédente (`KeyBindings.java:148-149`) |
| Mouvement | un `move` par bouton tenu, avec son numéro, sinon un `move` 0 (`:582-592`) | ewol : survol, entrée et sortie des widgets calculées par lui (`InputManager.java:205-275`) |
| Entrée, sortie | `enter` / `leave` sur 0 avec la position | ewol efface le survol (`EwolContext.java:566-575`) |
| Capture | `Robot` qui recentre, curseur transparent ; position envoyée = **`(-dx, +dy)`** en pixels d'écran (`:572`), le retour au centre n'envoie rien | dementia : `yaw -= dx·s`, `pitch += dy·s` (`HumanController.java:392-395`) : à droite il faut dx < 0, vers le bas dy > 0 |
| Touches sans caractère | `KeyKeyboard` (43 valeurs, `KeyKeyboard.java`) : flèches, pages, `START` (Origine), `END`, F1-F12, modificateurs gauche / droite, verrous, `INSERT`, `CONTEXT_MENU`… | raccourcis de fenêtre d'ewol (`EwolContext.java:339-352`) |
| Touches à caractère | `CHARACTER` + le caractère **tapé dans la disposition** (Maj, AltGr et verrou compris) ; avec Ctrl seul, celui de la touche sans Ctrl (`TypedCharacters`) ; Entrée **`'\n'`**, Tab `0x09`, Échap `0x1B`, Retour arrière `0x08`, Suppr `0x7F` | dementia lie par caractère en minuscule (`KeyChord.java:44-57`, `:82`), préréglage AZERTY `zqsd` + rangée `&é"'(-è_ç` (`KeyBindings.java:50-52`) ; ewol : Ctrl + `c` minuscule (`EventShortCut.java:171-196`) |
| Relâchement | avec **le caractère de l'appui** (Maj relâchée avant la touche : `'2'` appuyé reste `'2'` au relâchement) (`TypedCharacters`) | filtres de dementia (`AutoRepeatFilter`, `KeyPressFilter`) ; sinon une touche resterait tenue |
| Répétition | **Depuis le 2026-12-06** : une touche tenue donne **un `down`, des `downRepeat`, puis un seul `up`** au vrai relâchement ; une répétition n'est jamais un relâchement et `upRepeat` n'est plus envoyé. AWT retient le relâchement de la paire X11 (relâchement + appui de même `when`) jusqu'à l'appui qui le suit, au prochain événement de touche, au début de la frame suivante (sauf si l'appui de la paire attend dans la file) ou à la perte du focus (`KeyRepeats`) ; hors X11 l'appui d'une touche déjà tenue est un `downRepeat`. `GaleContext` passe `downRepeat`. Avant : relâchement puis haut + bas marqués, drapeau perdu dans `GaleContext` | `AutoRepeatFilter.java:67-76` (garde les répétitions des actions tenues, jette celles des actions à un coup) ; ewol agit à l'appui (`TextField.java:563`) |
| Modificateurs | `KeySpecial` tenu par la fenêtre à partir des touches : verrou Maj = **tenu**, pas l'état du verrou ; Maj droite envoie `SHIFT_LEFT` (`:392-401`) ; Alt → `ALT_LEFT`, AltGr → `ALT_RIGHT` ; `insert` basculé au relâchement d'Inser | ewol (raccourcis), dementia (accroupi sur Ctrl : le caractère reste la lettre) |
| Saisie de texte | aucune : `keyTyped` ignoré, donc **ni touche morte ni méthode de saisie** (`:524-527`) | — |

### 1.3 Qui en dépend

- **ewol** (domaine d'une autre session, lu seulement) : comptage des clics à lui (300 ms, 20 px, `InputManager.java:78-81`, dpi
  codé à 200 `:56`) ; bulles d'aide après 0,6 s de repos (`TooltipManager.java:50`) ; Tab pour le focus si personne ne l'a pris
  (`WidgetManager.java:524-532`) ; `TextEditing.isText` refuse les caractères de contrôle et les touches tenues avec Ctrl
  (`TextEditing.java:31`) ; Entrée accepte `'\r'` et `'\n'` (`EventEntry.java:27-34`) ; copier-coller **interne au processus**
  (le `ClipBoard` de gale est un bouchon) ; aucune forme de curseur demandée ; aucun `java.awt` de fenêtrage (images seulement) ; mise
  en page en pixels de la surface multipliés par une échelle d'interface de l'application (`Widget.java:495-503`), aucun DPI d'écran.
- **ege** : `Environement.java:382`, `:393` vers les contrôles de caméra ; boutons 1, 2, 3 et molette 4 / 5
  (`ControlCameraSimple.java:59-71`, `ControlCameraTerrainFPS.java:26`) ; Échap `0x1B` et Tab dans le labo (`LabWindow.java:139`,
  `:147`) ; répétition détectée par lui (`LabKeyRepeat.java:36-50`) ; capture par `LabView.java:628`.
- **dementia** : capture à l'ouverture de la partie, libérée en pause, en fin de partie et à l'arrêt (`GameScene.java:153`,
  `:472-485`, `:596`, `:655`) ; chaque delta appliqué tout de suite à la visée, sans lissage, la frame de simulation (1/60 s) ne lit que
  la visée absolue (`HumanController.java:258`, `GameWorld.java:1540-1545`) ; sensibilité 0,1-5,0 et inversion Y dans les options
  (`GameSettings.java:38-45`, `:100`) ; disposition par `--keys`, `keys.json` ou détectée au premier lancement par
  `setxkbmap` / `localectl` (`KeyboardLayoutDetector.java:17-50`) ; aucun traitement de la perte de focus (une touche relâchée hors
  de la fenêtre reste tenue) ; pas de plein écran ; vsync en marche par défaut ; taille de fenêtre par préréglages.
- **Éditeurs** (eMapFactory, eMapFactoryZeroK) : `Gale.init()` sans choix, donc AWT + GL par défaut ; interface tout ewol (pas de
  Swing, pas de `JFileChooser`), `java.awt` pour des images seulement ; caractères, molette avec modificateurs, glisser au milieu et à
  droite, Ctrl+Z / Y (`ApplScene.java:544-558`) ; ni capture, ni curseur, ni presse-papiers. **Rien ne les attache à AWT** : ils
  pourraient passer à SDL + GL plus tard, sans que S1 le décide.

### 1.4 Ce que la fenêtre SDL n'a pas encore

| | Fenêtre AWT (GL) | Fenêtre SDL (Vulkan) aujourd'hui |
|---|---|---|
| Clavier, souris, molette | oui (§1.2) | **non** : types `0x300` à `0x12FF` → une ligne `INFO` « lot S1 » (`SdlWindow.java:248`) |
| Capture du pointeur | `Robot` + curseur transparent | **non** (`:336`), `isPointerGrabbed()` faux |
| Saisie de texte, méthode de saisie | non | non |
| Formes du curseur | non (`setCursorThreadGUI` journalise, `GaleContext.java:1224` ; `GaleApplication.setCursor:301` ignore son argument) | non |
| Presse-papiers système | non (`ClipBoard` est un bouchon) | non |
| DPI | taille du composant AWT | taille en pixels (`PIXEL_SIZE_CHANGED`), sans `SDL_WINDOW_HIGH_PIXEL_DENSITY` ; `setSize` en coordonnées de fenêtre |
| Plein écran | maximisé puis `setUndecorated(true)` (`AwtWindow.java:715`), que la javadoc de `Frame` interdit sur une fenêtre affichée : il levait `IllegalComponentStateException` ; **corrigé en S4.7** : `AwtFullScreen` confie la fenêtre à son écran (`GraphicsDevice.setFullScreenWindow`), ne lève jamais et dit l'état réellement atteint | **non** (`:331`) |
| Écrans | liste AWT, centrer, changement d'écran | **liste vide** (`:346`), `setMonitor` journalise (`:320`) |
| Focus | non transmis | ignoré |
| Synchronisation verticale | intervalle d'échange (`GlSwapInterval`) | mode de présentation (R6.7) |
| Contexte GL | `AWTGLCanvas` de lwjgl3-awt, 4 échantillons (1 sous Xvfb) | **non** : `VULKAN` seul (`SdlWindowProvider.supports`) |
| Cadence | budget de frame (`targetFps`, `runFrame`, `AwtWindow.java:662`) qui se réveille sur les actions postées | aucune cadence quand l'application dessine ; sinon attente SDL ≤ 10 ms (`:37`, `:215`), les actions d'un autre fil attendent autant |
| Icône, `openURL` | non | non |

### 1.5 Constats en passant (hors S1, signalés)

1. **Corrigé le 2026-12-06** : `GaleContext` perdait le drapeau de répétition (`downRepeat` n'arrivait jamais) et une répétition
   était une paire haut + bas. Le contrat est maintenant un `down`, des `downRepeat`, un `up` (§1.4, ligne « Répétition ») ; ewol
   ouvre sa porte `getKeyboardRepeat()` aux widgets qui éditent ou naviguent, dementia a adapté `AutoRepeatFilter` et
   `KeyPressFilter` (voir le `log.txt` de chacun).
2. `GaleApplication.setCursor:301` passe `this.cursor` au lieu de son argument.
3. ewol : `InputManager.java:102` appelle `grabPointerEvents` dans un commentaire (la capture d'ewol n'atteint pas gale) ;
   `TextField.java:321-323` déréférence `ClipBoard.get()`, toujours nul.
4. ege : `Ege3DSceneWidget.java:191` retranche l'origine du widget au delta de la capture (vrai seulement si le widget est à
   l'origine) ; à vérifier par la session ege.
5. dementia : deux touches liées à la même action tenue (avancer = `w` et Haut) : relâcher l'une arrête l'action
   (`HumanController.java:327`), aucun test ne le couvre.

## 2. Conception cible

### 2.1 Où le code va

- **`window.sdl.Sdl`** (FFM, à la main comme aujourd'hui) gagne : `SDL_GetKeyFromScancode`, `SDL_GetModState`,
  `SDL_StartTextInput`, `SDL_StopTextInput`, `SDL_SetWindowRelativeMouseMode`, `SDL_GetWindowRelativeMouseMode`,
  `SDL_GetWindowPixelDensity`, `SDL_SetWindowFullscreen`, `SDL_GetDisplays`, `SDL_GetDisplayBounds`, `SDL_GetDisplayName`,
  `SDL_GetPrimaryDisplay`, `SDL_GetDisplayForWindow`, `SDL_PushEvent`, `SDL_RegisterEvents`, `SDL_free`, et pour GL (S1.4)
  `SDL_GL_SetAttribute`, `SDL_GL_CreateContext`, `SDL_GL_MakeCurrent`, `SDL_GL_SwapWindow`, `SDL_GL_SetSwapInterval`,
  `SDL_GL_GetProcAddress`, `SDL_GL_DestroyContext` (tous présents dans les en-têtes 3.4.20 ; ≈ 40 fonctions au total).
- **Décalages des structures** (vérifiés par `offsetof` sur les en-têtes 3.4.20, x86_64) : clavier `windowID` 16, `scancode` 24,
  `key` 28, `mod` 32 (u16), `down` 36, `repeat` 37 ; texte `text` 24 (pointeur) ; mouvement `state` 24, `x` 28, `y` 32, `xrel` 36,
  `yrel` 40 ; bouton `button` 24 (u8), `down` 25, `clicks` 26, `x` 28, `y` 32 ; molette `x` 24, `y` 28, `direction` 32, `mouse_x` 36,
  `mouse_y` 40, `integer_x` 44, `integer_y` 48 ; événement 128 o. `integer_y` n'existe que depuis 3.2.12 : la fenêtre cumule `y`
  elle-même et le minimum reste SDL 3.2 (`RUNTIME.md`). Les constantes sont écrites dans `Sdl` et vérifiées par le script de S1.2
  contre `cc` sur les en-têtes, comme `vk-bindings.sh` (rien dans `mvn test`, qui ne charge jamais SDL3, V9).
- **`window.sdl.SdlInput`** (pur, sans FFM) : la traduction. Elle reçoit des événements déjà lus (`key(scancode, mod, down, repeat)`,
  `text(String)`, `motion(x, y, xrel, yrel)`, `button(n, down, x, y)`, `wheel(y)`, `enter`, `leave`, `focusLost`) et appelle le
  `WindowListener` ; son état : touches tenues (par scancode, avec ce qu'elles ont envoyé à l'appui), boutons tenus, cumul de la
  molette, mode texte, `KeySpecial`. Le caractère d'une touche lui vient d'une interface `KeyLayout` (`codePoint(scancode, mod)`),
  que la fenêtre implémente par `SDL_GetKeyFromScancode` et que les tests remplacent par une table AZERTY.
- **`window.sdl.SdlKeys`** (pur) : la table scancode → `KeyKeyboard` ou caractère de contrôle (§2.2).
- **`window.WindowBackend`** gagne `textInput(boolean)` (défaut vide : AWT et headless ne changent pas) ; `WindowContext` redéfinit
  `keyboardShowThreadGUI` / `keyboardHideThreadGUI` vers lui. Rien d'autre ne change dans `window`, `context` ni l'API publique,
  sauf la préférence de fenêtre de S1.7 (§2.10) et la surface GL de S1.4 (§2.9).

### 2.2 Clavier : scancodes, keycodes, caractères, AZERTY

SDL3 donne trois choses par touche : le **scancode** (position physique, celle d'un clavier US), le **keycode** (le caractère *non
modifié* de la touche dans la disposition) et l'état des modificateurs. L'API de gale, elle, ne connaît que `KeyKeyboard` ou un
caractère **modifié** (§1.2), et dementia lie ses actions à ces caractères. D'où les règles :

1. **Touches sans caractère, par scancode** (`SdlKeys`) : flèches ; `PAGEUP` / `PAGEDOWN` ; `HOME` → `START` ; `END` ;
   `PRINTSCREEN` → `STOP_DEFIL` et `PAUSE` → `WAIT` (les choix d'AWT) ; `INSERT` (bascule `insert` au relâchement) ; F1-F12 ;
   `CAPSLOCK` ; `NUMLOCKCLEAR` ; `LSHIFT` / `RSHIFT` → `SHIFT_LEFT` / `SHIFT_RIGHT` (AWT envoie `SHIFT_LEFT` pour les deux, personne ne
   les distingue) ; `LCTRL` / `RCTRL` ; `LGUI` / `RGUI` → `META_*` ; `LALT` → `ALT_LEFT` ; `RALT` → `ALT_RIGHT` (AltGr sur un clavier
   français) ; `APPLICATION` → `CONTEXT_MENU` ; `MENU`, `VOLUMEUP` / `VOLUMEDOWN`, `AC_HOME` → `HOME`, `AC_BACK` → `BACK`, `POWER`.
   Le pavé numérique sans verrou donne les flèches et pages (comme l'option `hide_numpad` de SDL ; AWT n'en faisait rien d'utile).
2. **Caractères de contrôle, par scancode** : `RETURN` et `KP_ENTER` → `CHARACTER '\n'` (`0x0A`, ce qu'AWT donne et ce que dementia
   attend : `KeyChord.java:82`, `MenuKey.java:22` ; le keycode de SDL serait `'\r'`) ; `TAB` → `0x09` ; `ESCAPE` → `0x1B` ;
   `BACKSPACE` → `0x08` ; `DELETE` → `0x7F`.
3. **Toute autre touche : `CHARACTER` + `SDL_GetKeyFromScancode(scancode, mod', false)`**, où `mod'` garde Maj, verrou Maj, AltGr
   (`SDL_KMOD_MODE`) et verrou numérique et **retire Ctrl, Alt et Méta** : c'est la règle de `TypedCharacters` (Ctrl + `z` reste `z`,
   Maj + Ctrl + `z` donne `Z`). **Jamais le champ `key` de l'événement** : l'option par défaut de SDL `french_numbers`
   (`SDL_HINT_KEYCODE_OPTIONS`, « french_numbers,latin_letters ») y met `'1'` pour la touche `&` d'un clavier AZERTY, ce qui casserait
   la rangée `&é"'(-è_ç` des emplacements d'arme de dementia ; avec `key_event = false`, les options ne s'appliquent pas. Une touche
   qui ne donne aucun caractère (code nul, ou masqué par `SDLK_SCANCODE_MASK` / `SDLK_EXTENDED_MASK`) n'envoie rien (une ligne `DEBUG`).
   Un point de code au-delà de `0xFFFF` n'entre pas dans un `char` : rien non plus.
4. **Relâchement avec ce que l'appui a envoyé** : la table des touches tenues est indexée par scancode, donc indépendante de Maj,
   d'AltGr et d'un changement de disposition entre l'appui et le relâchement (mieux qu'AWT, dont les touches sans code d'AWT
   changeaient de numéro avec AltGr). Un relâchement sans appui vu n'envoie rien.
5. **Répétition** : `repeat = true` d'une touche qui a envoyé un appui → **un appui marqué répétition** (`downRepeat`), avec le même
   caractère, jamais de relâchement (SDL filtre déjà les faux relâchements de X11) ; le seul `up` vient au vrai relâchement. Même
   suite qu'AWT depuis le 2026-12-06 (avant : haut puis bas marqués, drapeau perdu dans `GaleContext`).
6. **`KeySpecial` lu dans `mod`** à chaque événement de clavier, plutôt que tenu à la main (un événement du pointeur porte ce qu'a
   laissé le dernier événement de clavier lu avant lui, jamais `SDL_GetModState`, qui est l'état de la fin de la file : SDL pompe tout
   avant la première lecture ; il ne sert qu'à l'ouverture de la fenêtre et à la prise du focus, correction du 2026-12-25) :
   Maj, Ctrl, Alt, Méta gauche et droite, AltGr = `RALT` ou `MODE` → `altRight`. Écart voulu : le verrou Maj et le verrou numérique
   deviennent **l'état du verrou** (AWT : la touche tenue) ; aucun appelant ne lit `getCapsLock` pour taper (les caractères arrivent
   déjà en capitales), à vérifier par une recherche en S1.1. `insert` reste basculé par la fenêtre.
7. **Disposition** : rien à faire au changement (`SDL_EVENT_KEYMAP_CHANGED`) : le caractère est demandé à chaque appui. La détection
   de dementia (`setxkbmap`, `localectl`) ne dépend pas de la fenêtre ; elle reste juste.
8. **Pas de touche physique dans l'API en S1** (Q-S1-4) : lier par position (ZQSD = WASD quelle que soit la disposition) demande un
   champ de plus dans l'événement de clavier, donc ewol et `GaleApplication.onKeyboard` ; les préréglages AZERTY / QWERTY de dementia
   couvrent le besoin d'aujourd'hui.

AltGr sous X11 et Wayland (`RALT` avec `SDL_KMOD_MODE` ?) et le troisième symbole qu'en tire `SDL_GetKeyFromScancode` (`€`, `@`)
sont **à prouver par la sonde** S1.0 (`setxkbmap fr` sur Xvfb).

### 2.3 Souris, molette, capture relative

- **Boutons** : 1, 2, 3 tels quels (mêmes numéros qu'AWT) ; X1 / X2 de SDL (4, 5) → **6 / 7**, pour ne pas heurter la molette ;
  personne ne s'en sert.
- **Position** : `(x·d, hauteurPixels - y·d)`, `d = SDL_GetWindowPixelDensity` (1 tant que la fenêtre n'est pas `HIGH_PIXEL_DENSITY`,
  §2.8) : pixels de la surface, origine en bas à gauche, comme AWT.
- **Mouvement** : un `move` par bouton tenu, sinon 0, comme AWT ; pas de regroupement des mouvements d'un même tour (dementia applique
  chaque delta et borne le tangage à chacun : regrouper changerait le résultat près de la borne).
- **Molette** : `y` cumulé ; chaque cran entier → un appui + relâchement, **5 si `y > 0`** (vers l'avant, « away from the user »),
  **4 si `y < 0`**, à la position du pointeur ; `direction` (`FLIPPED`, défilement naturel) laissé tel que le système le donne,
  comme AWT ; `x` ignoré (personne ne défile à l'horizontale par la molette, ewol le fait par Maj).
- **Entrée et sortie** : `SDL_EVENT_WINDOW_MOUSE_ENTER` / `LEAVE` → `enter` / `leave` sur 0 ; `enter` est à la position réelle du pointeur (`SDL_GetMouseState`, lue quand la fenêtre a le focus de la souris, corrections de R4.6i), `leave` à la dernière position vue.
- **Capture** : `grabPointer(true)` → `SDL_SetWindowRelativeMouseMode(fenêtre, true)` : curseur caché, confiné, mouvement relatif
  (X11 : XInput2 brut ; Wayland : `pointer-constraints` + `relative-pointer` ; Windows : entrée brute). Chaque `MOUSE_MOTION` envoie
  la position **`(-xrel, +yrel)`** (le signe d'AWT, ce que dementia attend), sans facteur de densité (un delta n'est pas une position),
  en virgule flottante. Un refus de SDL (compositeur sans ces protocoles) → `WARN` avec `SDL_GetError`, `isPointerGrabbed()` faux :
  la partie reste jouable au clavier, et la ligne dit d'essayer `SDL_VIDEO_DRIVER=x11`. `isPointerGrabbed()` rend l'état demandé.
  **AWT suit la même règle** (depuis le correctif du premier mouvement, §7 « AWT jette le premier mouvement de la capture ») : un mouvement jeté après la prise de la capture et après chaque retour du focus pendant elle.
- **Accélération** (Q-S1-2) : par défaut SDL donne des deltas **bruts** (sans l'accélération du système) ; AWT donnait des deltas de
  pointeur accélérés. Recommandé : brut, la sensibilité du jeu (0,1-5,0) étant le seul réglage ; `SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE`
  redonnerait la sensation d'AWT.
- **Perte de focus** : SDL suspend la capture et la rend au retour du focus ; il relâche aussi les touches tenues (événements
  `KEY_UP`, `SDL_ResetKeyboard`) ; la fenêtre relâche en plus les **boutons** tenus. Écart voulu avec AWT, où une touche ou le tir
  relâchés hors de la fenêtre restaient tenus (dementia n'a pas de traitement du focus, §1.3) : à prouver en S1.0 pour les touches.

### 2.4 Saisie de texte

- `keyboardShow()` → `WindowBackend.textInput(true)` → `SDL_StartTextInput(fenêtre)` ; `keyboardHide()` → `SDL_StopTextInput`. ewol
  les appelle déjà au focus de `TextField` et `TextArea` (§0) : **aucun changement d'ewol**. AWT et headless : rien (défaut vide).
- **En mode texte**, les caractères viennent de `SDL_EVENT_TEXT_INPUT` (UTF-8, copié aussitôt : SDL libère sa mémoire au tirage
  suivant) : chaque `char` UTF-16 imprimable → `CHARACTER` appui puis relâchement. Le chemin des touches n'envoie plus que : les
  `KeyKeyboard`, les caractères de contrôle (§2.2.2), et les accords avec Ctrl, Alt ou Méta **sans** AltGr (Ctrl + `c` minuscule pour
  les raccourcis d'ewol : SDL n'envoie pas de texte pour un caractère de contrôle). Une touche à caractère sans accord n'envoie rien
  par ce chemin, sinon le caractère arriverait deux fois.
- **Gains** : touches mortes (`^` puis `e` → `ê`), composition, méthodes de saisie (le texte validé ; pas d'aperçu de composition :
  ewol n'a pas d'interface pour cela, le système dessine la sienne ; `SDL_SetTextInputArea` demanderait le rectangle du curseur à ewol,
  plus tard, sur demande). Sur le Steam Deck, `SDL_StartTextInput` devrait ouvrir le clavier à l'écran de Steam, ce que
  `keyboardShow` veut dire dans gale (« virtual keyboard ») : à vérifier en S4.
- **Hors mode texte** (le jeu, les menus sans champ), les caractères viennent des touches (§2.2.3), comme AWT : pas de touche morte,
  comme aujourd'hui. Une touche appuyée avant `textInput(true)` est relâchée par la table du §2.2.4.

### 2.5 Fil d'exécution

- SDL vidéo, événements, saisie, capture, plein écran, curseur, presse-papiers : **tous sur le fil de la boucle**, celui de
  `Gale.run` (sur macOS le fil principal, `-XstartOnFirstThread`, déjà vérifié par `Sdl.mainThreadProblem`). Les réglages de
  `WindowBackend` y arrivent déjà par `postActionToGui` (contrat de `WindowBackend`). `SDL_GetKeyFromScancode` n'est pas sûr entre
  fils : appelé dans `handle`, jamais ailleurs. Jamais d'appel SDL depuis `GaleAsync`, le son ou le serveur de débogage de dementia.
- **Réveil** : une action postée d'un autre fil attend aujourd'hui jusqu'à 10 ms. `WindowBackend.wakeUp()` (défaut vide), appelé par
  `WindowContext` quand une action entre dans la file GUI hors du fil de la boucle, pousse un événement utilisateur
  (`SDL_RegisterEvents(1)` à l'ouverture, `SDL_PushEvent`, sûr entre fils) qui réveille `SDL_WaitEventTimeout` (R6.7, « Pour S1 »).

### 2.6 Boucle : rendu continu ou à la demande

- Un tour : `SDL_PollEvent` jusqu'au bout → `processEvents` (les entrées arrivent à l'application) → `drawFrame` → `processEvents`. Les
  entrées d'un tour sont donc vues avant le dessin du même tour : la latence ajoutée par gale est au plus le reste du tour.
- **Cadence d'AWT** : quand l'application a dessiné, attendre le reste du budget (`frameTimeMs`, `targetFps` 60 par défaut) par
  tranches de `SDL_WaitEventTimeout`, en traitant chaque événement dès qu'il arrive (comme `runFrame` d'AWT, qui se réveille sur la
  file GUI) ; avec la synchronisation verticale, la présentation consomme d'habitude ce budget. Sans dessin : l'attente de 10 ms d'au
  plus aujourd'hui, réveillée par SDL ou par `wakeUp`. Aujourd'hui la fenêtre SDL ne cadence pas quand l'application dessine (vsync
  coupé : une boucle à 100 % d'un cœur) : écart avec AWT que S1.3 referme, pour que le jeu se comporte pareil dans les deux.
- **Continu ou à la demande** reste le choix de l'application (`markDrawingIsNeeded`) : le jeu en partie redessine à chaque tour, les
  menus à la demande. Le rendu forcé quand l'overlay de Steam est ouvert (`RENDER_BACKENDS.md` §7) est pour S3 : rien à préparer
  dans la fenêtre.

### 2.7 Ce qu'on ne fait pas dans S1

Formes du curseur (personne ne les demande, et `GaleApplication.setCursor` est faux, §1.5), presse-papiers système (ewol copie dans
son processus ; il faudrait `ClipBoard` réel et ewol qui s'en serve : une demande à la session ewol), icône, `openURL`, manettes et
Steam Input (S3 ; SDL3 les sert, le lot les branchera sur une API d'entrée de jeu à concevoir alors), mode exclusif plein écran,
haute densité (§2.8), clavier et souris multiples.

### 2.8 Plein écran, écrans, DPI, focus

- **Plein écran** : `SDL_SetWindowFullscreen(fenêtre, true)` sans mode, c'est-à-dire **sans bordure à la taille du bureau** (pas de
  changement de mode, Alt+Tab sans heurt, ce que le Steam Deck et gamescope attendent) ; la taille arrive par `PIXEL_SIZE_CHANGED`.
- **Écrans** : `SDL_GetDisplays` → `MonitorInfo` (indice = rang dans la liste, nom, position et taille par `SDL_GetDisplayBounds`,
  principal par `SDL_GetPrimaryDisplay`) ; `setMonitor(i)` → centrée sur l'écran (`SDL_WINDOWPOS_CENTERED_DISPLAY(id)`) ;
  `SDL_EVENT_WINDOW_DISPLAY_CHANGED` → `monitorChanged` ; `placed` donne l'écran de `SDL_GetDisplayForWindow`. L'ordre des écrans de
  SDL peut différer de celui d'AWT : un indice enregistré par une application peut changer d'écran à la bascule (dementia n'en
  enregistre pas).
- **DPI** : pas de `SDL_WINDOW_HIGH_PIXEL_DENSITY` en S1 : X11 et le Steam Deck sont à une densité de 1 ; sous Wayland mis à l'échelle
  ou macOS, le compositeur agrandit l'image (floue) plutôt que d'imposer à ewol des pixels deux fois plus petits. La fenêtre convertit
  pourtant ses positions par la densité et `setSize` par son inverse (gale parle en pixels, `SDL_SetWindowSize` en coordonnées de
  fenêtre) : le jour où ewol suit le DPI (son domaine), il suffira d'allumer le drapeau. `WINDOW_DISPLAY_SCALE_CHANGED` : une ligne
  `DEBUG`.
- **Focus** : `FOCUS_LOST` relâche ce qui est tenu (§2.3) ; `FOCUS_GAINED` rend à SDL son focus souris (§7, fait 4) et ne relâche rien. **Depuis S4.7 (2026-12-13)** la fenêtre dit aussi le focus à
  l'application (`WindowListener.focusChanged`, à l'ouverture d'après `SDL_WINDOW_INPUT_FOCUS`, puis à chaque événement ; `GaleContext.onFocusChange` appelle
  sur la boucle, avant l'image, une fois par changement) : dementia met la partie en pause à la perte (`FocusPause`).
- **Plein écran** (fait en S4.7) : `SdlWindow.setFullScreen` appelle `SDL_SetWindowFullscreen(fenêtre, bool)` sans jamais fixer de mode : sans bordure à la
  taille du bureau, comme ci-dessus. Mesuré sous Xvfb + awesome : la fenêtre prend la taille de l'écran (1920 x 1080 pour un écran de cette taille) et le jeu
  recommence à dessiner à cette taille. L'état n'est plus noté à la demande : la fenêtre le dit (`WindowListener.fullScreenChanged`, à l'acceptation de
  SDL puis aux événements `ENTER_FULLSCREEN` / `LEAVE_FULLSCREEN`, que le gestionnaire de fenêtres envoie même pour un changement venu de lui), un refus le
  laisse tel quel et `GaleContext.getFullScreen()` le suit. En AWT, `AwtFullScreen` (fenêtre confiée à son écran, sans `setUndecorated`) ne lève jamais.
  Le choix de l'écran (`setMonitor`, `monitors()`) reste journalisé : le Deck n'a qu'un écran.

### 2.9 GL dans la fenêtre SDL, et LWJGL

**Pourquoi dans S1.** Le jeu ne tourne sous Vulkan qu'à la fin de R4 (R4.2 et R4.5 ; la façade lève). Sans GL dans SDL, les entrées
de S1 ne s'éprouvent que sur une application de test, et la bascule du jeu attend R6bis. Avec GL, le jeu joue dans la fenêtre SDL
tout de suite, `smoke.sh` le prouve sous Xvfb + llvmpipe, les 6 images de référence le comparent à AWT au pixel, et R6bis n'aura plus
qu'à changer de backend, pas de fenêtre.

**Comment, sans briser la couture** (`window.sdl` ne nomme ni `render.gl` ni `org.lwjgl`, `BackendSeamRatchetTest`) :

- `window.GlContextSurface extends RenderSurface` (nouveau, sans LWJGL) : `long procAddress(String)` (`SDL_GL_GetProcAddress`).
  `SdlWindowProvider.supports(OPENGL)` devient vrai, `defaultFor(OPENGL)` **reste faux** (le choix par défaut de GL reste `awt`,
  les éditeurs n'y voient rien ; la bascule est §2.10).
- `SdlWindow.open` pour `OPENGL` : attributs avant la fenêtre, les mêmes que `GlAwtSurface` : 4 échantillons, **profil de
  compatibilité** (les shaders hérités sans `#version` en ont besoin ; l'exigence 4.5 est vérifiée après coup par `GlDevice`, comme
  aujourd'hui), profondeur et pochoir à relire dans le `GLData` d'aujourd'hui ; fenêtre `SDL_WINDOW_OPENGL | SDL_WINDOW_RESIZABLE` ;
  si SDL refuse les 4 échantillons (Xvfb n'a pas de visuel multi-échantillon : lwjgl3-awt y retombe à 1), une seconde fenêtre sans,
  et une ligne `INFO` ; `SDL_GL_CreateContext` (courant sur le fil de la boucle, qui est celui de l'ouverture), `runWithContext` le
  rend courant, `SDL_GL_SwapWindow` quand `drawFrame` a dessiné, `SDL_GL_SetSwapInterval(0|1)` au tour qui suit `setVsync` (à la
  place de `GlSwapInterval`, R6.7 « Pour S1 »), `SDL_GL_DestroyContext` avant la fenêtre.
- `render.gl.GlBackendProvider.create` : quand la surface est une `GlContextSurface`, `GL.create(FunctionProvider)` (une fois par
  processus) avec un fournisseur qui demande à la surface, puis `GL.createCapabilities()`, puis `GlDevice` comme aujourd'hui. Sous
  Wayland SDL fait un contexte EGL : le fournisseur explicite évite que LWJGL charge GLX de lui-même.
- La capture (`FrameCapture`, `captureWindow`) lit le tampon par défaut comme sous AWT : rien à changer.

**Ce que le jeu quitte et ce qui reste.** Sous `sdl` + `gl`, le jeu ne charge plus Swing, l'EDT, lwjgl3-awt ni lwjgl-jawt ; le
rendu tourne sur le fil de `Gale.run`. Il garde LWJGL `core` et `opengl` pour `render.gl` et pour ce que la façade et les ressources
héritées appellent jusqu'à la fin de R4 (`backend3d/OpenGL.java`, `ColorBuffer.java`, `resource/ResourceTexture.java`).
`java.awt` reste pour les images (`BufferedImage`, `ImageIO`) : la boucle tourne sous `-Djava.awt.headless=true` pour prouver
qu'aucune fenêtre AWT n'est ouverte (S1.5). **Aucun LWJGL du tout** demande des liaisons GL en FFM (≈ 180 fonctions GL distinctes
dans `render.gl`, `backend3d` et `resource`, un générateur depuis `gl.xml` comme `VkBindgen`) : un lot à part, à décider après R6bis
selon que GL reste le repli livré (Q-S1-1, option c).

### 2.10 La bascule du jeu

- **Préférence de l'application** (Q-S1-3) : `GaleApplication.setPreferredWindow(String)` avant `Gale.run`. `Backends.select` :
  `-Dgale.window` d'abord (rien ne change pour qui le donne) ; sinon la fenêtre préférée si elle montre l'API du backend et que sa
  sonde (`WindowBackendProvider.unavailable(api)`, déjà là : SDL3 absent, pas d'affichage, mauvais fil sur macOS) ne dit rien ;
  sinon la fenêtre par défaut de l'API, avec **une** ligne `WARN` qui donne la raison, comme le repli des backends (`RUNTIME.md`,
  « Choice and fallback »).
- **dementia** : `setPreferredWindow("sdl")` dans son `main` et une option `--window=awt|sdl` pour revenir à AWT à la main ;
  `smoke.sh`, `reference-images.sh` et `play.sh` suivent sans rien changer (`SMOKE_WINDOW` force l'une ou l'autre).
- **Chaîne de repli** (R6bis faite le 2026-12-13) : `vulkan` + `sdl` → `gl` + `sdl` → `gl` + `awt` ; avant R6bis : `gl` + `sdl` → `gl` + `awt`.
- **Éditeurs** : ne demandent rien, restent en AWT + GL ; rien n'est touché chez eux.
- **Quand** : après l'essai à la main de l'utilisatrice (S1.6), dans S1.7.
- **Fait en S1.7 (2026-12-13)** : tout ce qui précède, plus `Gale.setPreferredWindow(String)` (statique, le jumeau de `Gale.setIcon`) :
  `Ewol.run` fait lui-même son `GaleApplication` (`EwolContext`), le `main` de dementia n'en tient pas avant `Gale.run`, et `onCreate`
  vient quand la fenêtre est déjà ouverte ; la préférence de l'application, si elle en a une, passe devant la statique. Le `WARN` n'est
  dit que pour une fenêtre qui montre l'API mais ne peut pas s'ouvrir ici (ou dont le nom est inconnu) ; une fenêtre préférée qui ne
  montre pas l'API (SDL avec le backend `null`) donne la fenêtre par défaut de l'API sans bruit. Détails et faits : §7, « S1.6 » et « S1.7 ».

## 3. Vérifications

Règles : jamais le pilote NVIDIA dans une vérification automatique. Vulkan : lavapipe seul (`VK_DRIVER_FILES` vers
`lvp_icd.json`, couches implicites coupées, comme les `tools/vk-*`) ; GL : llvmpipe (le GLX de Xvfb est celui de Mesa ;
`LIBGL_ALWAYS_SOFTWARE=1`, `__GLX_VENDOR_LIBRARY_NAME=mesa`, et `__EGL_VENDOR_LIBRARY_FILENAMES` vers `50_mesa.json` au cas où SDL
choisirait EGL, puisque `10_nvidia.json` est installé sur ce poste). Scripts sous `lourd -c`, sorties dans des fichiers. Jamais le jeu
hors de `smoke.sh` (`dementia/CLAUDE.md:47-64`) ; aucune fenêtre sur l'écran de l'utilisatrice ; l'essai sur l'écran est le sien.

1. **Tests purs** (`mvn test`, sans SDL) : `SdlInputTest` et `SdlKeysTest` sur des suites d'événements, avec une disposition AZERTY
   factice : chaque ligne du §1.2 (positions, boutons, molette 5 / 4 et cumul, mouvement par bouton tenu, `(-xrel, +yrel)`,
   relâchement avec le caractère de l'appui sous Maj et AltGr, `downRepeat` à la répétition, Ctrl + lettre, Entrée `'\n'`, Tab, Échap,
   Suppr, rangée `&é"'(-è_ç`, mode texte sans double caractère, accords en mode texte, perte de focus) ; les cas de
   `TypedCharactersTest` repris un par un. Puis une application sur le périphérique **nul** (`HeadlessWindow` + `-Dgale.backend=null`)
   à qui l'on donne ces appels de `WindowListener` : ce qu'`onPointer` / `onKeyboard` reçoivent, au bout de `GaleContext`.
   `BackendsTest` (fournisseurs factices) pour la préférence de fenêtre et son repli.
2. **`tools/sdl-input-check.sh`** (sans X : pilote `offscreen`, lavapipe, comme `vk-swapchain-check.sh`) : les constantes de `Sdl`
   contre `cc` sur les en-têtes, puis une application de test qui pousse de **vraies structures** SDL (`SDL_PushEvent` : touches,
   texte, mouvement, boutons, molette, focus) et écrit ce que reçoit l'application ; comparé à l'attendu. Prouve la lecture FFM, pas
   la disposition (le pilote `offscreen` n'en a pas) ni la souris relative.
3. **`tools/sdl-x11-input-check.sh`** (Xvfb, pilote `x11` de SDL, `setxkbmap -display … fr`, `xdotool`) : la même application, sous
   Vulkan lavapipe (surface Xlib) puis, après S1.4, sous GL llvmpipe ; des codes de touche (`xdotool key 10` = la touche `&` /
   `1`) plutôt que des noms ; attendus : `&`, `é`, `2` sous Maj et relâché `2`, `€` sous AltGr, `ê` par la touche morte en mode texte
   et rien de composé hors mode texte, Ctrl + `c`, Entrée `'\n'`, molette, `mousemove_relative` sous capture → `(-dx, +dy)`,
   perte de focus (une autre fenêtre X prend le focus). C'est la preuve de la sonde S1.0 rendue durable.
4. **`smoke.sh` sous SDL** (S1.5) : `SMOKE_WINDOW=sdl` ajoute `-Dgale.window=sdl -Dgale.backend=gl -Djava.awt.headless=true` et
   `SDL_VIDEO_DRIVER=x11` ; la recherche de la fenêtre (`xdotool search --pid`, `_NET_WM_PID` que SDL pose aussi) et le clic de focus
   ne changent pas, à vérifier ; mêmes scénarios. En plus de « vivant, pas d'exception », un scénario d'entrées vérifié par l'API de
   débogage de dementia (`--debug-api`) : avancer avec `z` sous `--keys=azerty` et `setxkbmap fr`, tourner par `move`, changer d'arme
   par la molette et par `&`, pause par Échap ; **le même état sous `SMOKE_WINDOW=awt` et `sdl`**.
5. **Images de référence sous SDL** (S1.4) : `reference-images.sh compare` avec la fenêtre `sdl` sous GL : **6 scènes à 0 px**
   contre les références d'AWT (même llvmpipe, 1 échantillon des deux côtés ; la taille de la surface doit être la même : AWT met la
   taille demandée sur le cadre, SDL sur la surface, égales sous Xvfb sans gestionnaire de fenêtres, ce que la capture prouve). Les
   images ne prennent aucune entrée.
6. **Une relecture d'entrées de gale** (un fichier d'événements rejoué par la fenêtre, indexé par frame) n'est **pas** prévue : elle
   ne prouverait que la traduction, que les points 1 à 3 couvrent, et dementia a déjà son entrée scriptée qui respecte l'équité
   (l'`intent` de l'API de débogage, `DebugCommands.java:184-200`). Elle redevient le repli si la sonde S1.0 montre que `xdotool` ne
   peut pas piloter le mode relatif sous Xvfb.

## 4. Sous-lots

Chaque sous-lot fait un ou deux commits par dépôt, garde tous les builds verts, laisse les 6 scènes de dementia à 0 px sous AWT, et
écrit ses faits au §7 (un commit de doc). Ordre : S1.0 → S1.1 → S1.2 → S1.3 ; S1.4 dès S1.0 ; S1.5 après S1.2 et S1.4 ; S1.6 après
S1.5 ; S1.7 après S1.6.

| Lot | Dépôts, commits | Contenu | Prouvé par | En parallèle de R4.5 |
|---|---|---|---|---|
| **S1.0** sonde | aucun (scratch) ; faits au §7 | sur Xvfb + pilote `x11` : `xdotool` atteint SDL (touches, boutons, molette) ; `mousemove_relative` sous mode relatif (XInput2 brut) ; `setxkbmap fr` : `&`, `é`, AltGr, touche morte en mode texte ; `KEY_UP` à la perte de focus ; un contexte `SDL_GL_*` sur llvmpipe avec `GL.create(FunctionProvider)` et le repli à 1 échantillon | les sorties de la sonde, écrites au §7 ; un échec change le §3 avant S1.1 | oui (gale seul, rien de commis) |
| **S1.1** traduction pure | gale 1–2 | `SdlInput`, `SdlKeys`, `KeyLayout` ; `WindowBackend.textInput` (défaut vide) et `keyboardShow` / `Hide` dans `WindowContext` | `SdlInputTest`, `SdlKeysTest`, application sur le périphérique nul (§3.1) ; AWT inchangé (6 × 0 px) | oui |
| **S1.2** entrées de la fenêtre SDL | gale 1–2 | liaisons et décalages (§2.1) ; `handle` → `SdlInput` ; capture relative, mode texte, focus, plein écran, écrans, densité ; `tools/sdl-input-check.sh`, `tools/sdl-x11-input-check.sh` | les deux scripts (Vulkan lavapipe), `vk-swapchain-check.sh` et `vk-fallback-check.sh` inchangés, `BackendSeamRatchetTest` à 0 | oui |
| **S1.3** boucle | gale 1 | cadence d'AWT (§2.6), `WindowBackend.wakeUp` et l'événement utilisateur ; latence mesurée (horodatage SDL → `onPointer`, en `DEBUG`) | `sdl-input-check.sh` : une action postée d'un autre fil servie en moins de 2 ms (au lieu de 10), la boucle sous 60 images/s vsync coupé ; `vk-swapchain-check.sh` | oui |
| **S1.4** GL dans SDL | gale 1–2 | `GlContextSurface`, `SdlWindow` sous `OPENGL`, `GlBackendProvider` par `FunctionProvider`, intervalle par SDL | `gl-device-check.sh` et `render-api-check.sh` avec la fenêtre `sdl` (0 px contre AWT) ; `reference-images.sh compare` sous `sdl` : 6 × 0 px ; `sdl-x11-input-check.sh` sous GL | oui (le jeu n'est que lu ; `render.gl` touché à peine : prévenir si R4 y commet) |
| **S1.5** `smoke.sh` sous SDL | dementia 1 (outils) | `SMOKE_WINDOW`, `SMOKE_XKB`, variables de Mesa, scénario d'entrées vérifié par l'API de débogage (§3.4) | `smoke.sh` AWT et SDL : même état ; `HumanControllerTest`, `AutoRepeatFilterTest`, `KeyPressFilterTest`, `ObserverDeterminismTest` inchangés | oui, autre fichier du même dépôt : se rebaser |
| **S1.6** essai à la main (**fait le 2026-12-13**) | aucun ; faits au §7 | l'utilisatrice, sur son écran (NVIDIA, Wayland labwc) : une partie sous `gl` + `sdl` (visée, AZERTY, Échap, un champ de texte avec `ê`, molette, perte de focus), puis la démo d'entrées sous Vulkan ; sensibilité jugée (Q-S1-2) ; le pilote vidéo que SDL a pris (`SDL window … on the video driver`) | son verdict | — |
| **S1.7** bascule (**faite le 2026-12-13**) | gale 1, dementia 1 | `setPreferredWindow`, repli et `WARN`, `RUNTIME.md` ; dementia : préférence `sdl`, `--window`, `RUN.md`, `CLAUDE.md` | `BackendsTest` ; `smoke.sh` par défaut sous SDL, `--window=awt` sous AWT ; éditeurs inchangés (compilés, AWT au journal) | oui |

Après S1 : R6.10 lance `smoke.sh` sous `vulkan` + `sdl` dès que R4 est fini (`RENDER_R4_GAME.md` §4.1), puis R6bis.

**Coordination avec la session ewol.** S1 ne demande **rien** à ewol (`keyboardShow` / `keyboardHide` existent et sont appelés).
À lui transmettre, par l'utilisatrice ou par message, sans bloquer S1 : les constats 1 et 3 du §1.5 (le drapeau de répétition
perdu et sa porte, la capture commentée, le presse-papiers nul) ; plus tard et seulement s'il le veut, le rectangle du curseur pour
`SDL_SetTextInputArea`, un presse-papiers système et la haute densité. Tout changement d'ewol est sa décision.

## 5. Risques

- **Latence d'entrée.** gale ajoute au plus le reste d'un tour (§2.6) ; la vraie latence est celle de la présentation (deux frames en
  vol sous Vulkan, l'échange de GL). Le `Robot` d'AWT recentrait le pointeur par le serveur X, avec un aller-retour de plus : SDL ne
  devrait pas être plus lent. Mesurée en S1.3 (horodatage de SDL contre l'arrivée dans `onPointer`), jugée en S1.6.
- **Dispositions de clavier.** Le caractère vient de `SDL_GetKeyFromScancode` sans les options de keycode : à prouver sur AZERTY
  (S1.0), AltGr surtout. Les touches mortes restent sans effet hors des champs, comme sous AWT. La détection de disposition de dementia
  (`setxkbmap`, `localectl`) peut se tromper sous Wayland ou sur le Steam Deck : hors S1, le préréglage reste modifiable.
- **Capture du pointeur.** X11 : XInput2 brut, à prouver sous Xvfb avec `xdotool` (S1.0), sinon la relecture du §3.6. Wayland (la
  session de l'utilisatrice, labwc) : SDL3 choisit sans doute Wayland natif, qui exige `pointer-constraints` et `relative-pointer` du
  compositeur ; sans eux la capture échoue avec un `WARN` (§2.3) et `SDL_VIDEO_DRIVER=x11` (XWayland) reste le secours. Sous Wayland
  la position de la fenêtre n'est ni lue ni posée (`placed` à 0, `setPosition` sans effet). Steam Deck : gamescope sert X11, le mode
  relatif y est l'usage courant des jeux ; essai en S4.
- **Overlay de Steam.** La fenêtre native est ce qu'il demande ; ses raccourcis (Maj + Tab) prennent le clavier quand il s'ouvre et
  SDL reçoit une perte de focus : touches et boutons relâchés (§2.3), mieux qu'AWT. Rendu continu et pause pendant l'overlay : S3. Le
  script de lancement doit garder `LD_PRELOAD` et la couche Vulkan de Steam (S4).
- **Déterminisme et équité.** Les contrôleurs n'écrivent que `ControlIntent`, la simulation avance par pas fixes de 1/60 s et ne lit
  que la visée absolue (`dementia/CLAUDE.md:146-155`, `GameWorld.java:1500-1516`) : S1 ne change que la source des événements, pas le
  moment où la frame les échantillonne. La suite d'appels est celle d'AWT (répétition en `downRepeat` depuis le 2026-12-06, caractère de l'appui, signes), donc
  `AutoRepeatFilter` et `KeyPressFilter` gardent leur sens. Trois écarts, voulus et sans effet sur l'équité entre joueurs et robots :
  deltas bruts en virgule flottante (Q-S1-2), touches et boutons relâchés à la perte du focus, verrou Maj lu comme état. Les robots et
  l'`intent` de l'API de débogage ne passent pas par la fenêtre.
- **Surface de taille différente** sous SDL et AWT (cadre contre surface) : les images de référence la verraient (S1.4).
- **Xvfb sans visuel multi-échantillon** : SDL refuse la fenêtre GL à 4 échantillons au lieu de retomber comme lwjgl3-awt ; d'où la
  seconde tentative (§2.9), prouvée par la sonde.
- **Version de SDL** : 3.2 minimum (`integer_y` lu nulle part) ; SDL3 du système sous Linux jusqu'à S4, qui livre la sienne.
- **Deux sessions dans dementia** : S1.5 et S1.7 touchent `tools/` et le `main` pendant que R4.5 touche les dessinateurs : petits
  commits, `git pull --rebase`, jamais de poussée forcée.

## 6. Questions

| # | Question | Options (recommandation d'abord) |
|---|---|---|
| Q-S1-1 | La fenêtre SDL offre-t-elle aussi un contexte OpenGL ? | **(a) oui, dans S1 (S1.4)**, par `SDL_GL_*` et les liaisons GL de LWJGL nourries par `SDL_GL_GetProcAddress` : le jeu joue dans SDL tout de suite, `smoke.sh` et les images de référence prouvent S1 sur le vrai jeu avant la fin de R4, le jeu quitte Swing, lwjgl3-awt et lwjgl-jawt ; LWJGL reste dans `render.gl`. (b) non, SDL reste réservée à Vulkan : S1 n'est prouvé que sur une application de test, le jeu bascule avec R6bis, quand R4 sera fini. (c) (a) et en plus les liaisons GL en FFM dans S1 (≈ 180 fonctions, un générateur depuis `gl.xml`) : plus aucun LWJGL, mais un lot de la taille de R6.1 qui retarde S1, pour un backend qui passe en maintenance à R6bis. |
| Q-S1-2 | La souris relative de la visée : brute ou avec l'accélération du système ? | **(a) brute** (le défaut de SDL, l'usage des jeux de tir) : le même geste donne le même angle quelle que soit la vitesse ; la sensation change, la sensibilité du jeu (0,1-5,0) se règle une fois en S1.6. (b) à l'échelle du système (`SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE`) : la sensation d'aujourd'hui sous AWT, accélération comprise. (c) les deux, au choix dans les options du jeu : une option de plus dans dementia et un réglage de plus dans gale. |
| Q-S1-3 | Comment le jeu choisit-il la fenêtre SDL ? | **(a) une préférence de l'application** (`setPreferredWindow("sdl")`) avec repli automatique sur AWT annoncé par un `WARN`, `-Dgale.window` toujours prioritaire, `--window=awt|sdl` dans dementia, après l'essai de S1.6 : les éditeurs ne changent pas. (b) `sdl` devient la fenêtre par défaut de GL pour toutes les applications : les éditeurs basculent aussi (rien ne les attache à AWT, §1.3), contre la décision qui les garde en AWT. (c) seulement par les scripts (`-Dgale.window=sdl` dans `play.sh`, `smoke.sh`, puis le lanceur de S4) : rien dans le code, mais un lancement nu reste en AWT. |
| Q-S1-4 | Les touches physiques (scancodes) entrent-elles dans l'API d'entrée ? | **(a) pas dans S1** : le caractère de la disposition reste le contrat, les préréglages AZERTY / QWERTY de dementia suffisent ; un lot plus tard, avec ewol, si dementia veut des liaisons indépendantes de la disposition (Steam Deck, Wayland où la détection se trompe). (b) dans S1 : un champ de plus dans `WindowListener.keyboard` et `GaleApplication.onKeyboard`, donc un changement d'ewol (sa session) et des liaisons de dementia par position. |

**Décisions (2026-12-06).** L'utilisatrice a délégué les décisions sur Q-S1-1 à Q-S1-4 à la session principale (« continue et prends les
décisions ») : les recommandations sont prises. Q-S1-1 (a) : un contexte GL dans la fenêtre SDL, dans S1, par LWJGL nourri par SDL.
Q-S1-2 (a) : souris relative brute. Q-S1-3 (a) : une préférence de l'application avec repli sur AWT, appliquée après l'essai de
l'utilisatrice (S1.6). Q-S1-4 (a) : pas de scancodes dans l'API de gale en S1.

## 7. Faits

Chaque sous-lot écrit ici ses commits, ses écarts avec ce texte, ce que ses vérifications ont montré et ce que le suivant doit savoir,
comme `RENDER_R4_GAME.md` §9.

### S1.0 : faits

Sonde du 2026-12-06, sans commit de code : SDL 3.4.20 (système, `libSDL3.so.0`), Xvfb 1280x800 à soi (`-displayfd`, GLX présent),
`SDL_VIDEO_DRIVER=x11`, Mesa 26.3.1 llvmpipe (`LIBGL_ALWAYS_SOFTWARE=1`, `__GLX_VENDOR_LIBRARY_NAME=mesa`), `xdotool`, sans gestionnaire
de fenêtres. Deux sondes de scratch : un programme C (`SDL_PollEvent` imprimant chaque événement) et une sonde Java FFM + LWJGL 3.3.3
(JDK 27). Les chiffres ci-dessous sont des sorties réelles.

1. **`xdotool` atteint SDL par le pilote `x11`** : `key <keycode>` → `KEY_DOWN` / `KEY_UP` (`scancode` SDL, `raw` = le keycode X) ; `click 1/2/3`
   → boutons 1/2/3 ; `click 8/9` → boutons SDL **4 / 5** (X1 / X2, d'où le 6 / 7 du §2.3) ; `click 4` → `WHEEL y=+1` (`integer_y=1`,
   `direction=NORMAL`), `click 5` → `WHEEL y=-1` : **`y > 0` = vers l'avant**, comme le §2.3. Les molettes ne produisent pas de bouton SDL.
   `mousemove` → `MOTION` (x, y entiers, `xrel` / `yrel` relatifs), `MOUSE_ENTER`, `FOCUS_GAINED` à `windowfocus` (sans gestionnaire,
   il faut `xdotool windowfocus`). Le `smoke.sh` qui clique pour donner le focus doit donc marcher tel quel ou presque.
2. **Mode relatif** : `SDL_SetWindowRelativeMouseMode(w, true)` rend vrai sous Xvfb. `mousemove_relative 10 5` → `xrel=+10 yrel=+5`,
   `-7 -3` → `-7 -3`, `0 20` → `0 +20` : **signes du pointeur X (droite et bas positifs)**, donc la position envoyée à gale
   `(-xrel, +yrel)` du §2.3 est la bonne. `mousemove` absolu donne aussi un delta (cible moins position réelle du pointeur) ; le premier
   `MOTION` après l'entrée en mode relatif est un delta de recentrage (ici `540, 350`) : **ignorer le premier mouvement après
   `grabPointer(true)`**, ou le tester par un delta aberrant. `xdotool` peut donc piloter le mode relatif : la relecture du §3.6 reste inutile.
3. **AZERTY** (`setxkbmap fr` ; attention, `setxkbmap -query` y affiche encore `us` sous Xvfb, c'est la table des touches qui compte ;
   `KEYMAP_CHANGED` arrive après). **`SDL_GetKeyFromScancode(sc, mod, false)`**, avec le `mod` de l'événement :
   - rangée des armes, `mod = 0` : `& é " ' ( - è _ ç à` (touches 10 à 19), exactement l'attendu ; lettres : keycode 24 → `a`, 38 → `q`, 52 → `w`.
   - Maj + `&` : `1` ; Maj + `é` : `2` (les chiffres sous Maj, comme AWT).
   - AltGr : l'événement porte **`mod = SDL_KMOD_MODE` (0x4000)**, et non `RALT` ; la touche elle-même est `scancode 230`, keycode `0x40000101`
     (`SDLK_MODE`). `AltGr + à` → `@` (0x40), `AltGr + "` → `#`, `AltGr + e` → `€` (0x20ac), `AltGr + =` → `}`. **L'AltGr de gale se lit
     donc `mod & MODE`** (le §2.2.6 « `RALT` ou `MODE` » suffit, `MODE` est celui qui arrive ici). Le `mod` de l'événement de la touche
     Maj elle-même contient déjà Maj (0x1) au `KEY_DOWN` et plus au `KEY_UP`.
   - **`french_numbers`** : appliquée à `event.key` (le keycode de l'événement) et par `SDL_GetKeyFromScancode(sc, mod, true)`, pas par
     `(sc, mod, false)`. Le défaut du hint `SDL_HINT_KEYCODE_OPTIONS` est `french_numbers,latin_letters` : `event.key` vaut `1 2 3 … 0`
     pour la rangée du haut (jamais `&`), même sans Maj. **Pour obtenir `&é"'(-è_çà`, appeler `SDL_GetKeyFromScancode(scancode, mod, false)`**
     (le design du §2.2 est donc correct) ; ou `SDL_SetHint("SDL_KEYCODE_OPTIONS", "none")` avant `SDL_Init`, qui rend `event.key` = `&` etc.
     (`latin_letters` ne joue pas sur AZERTY). À ne pas faire : lire `event.key`.
   - **Touche morte** : hors mode texte, `^` (keycode 34) donne un `KEY_DOWN` de scancode 47 avec `key = 0x4000002f` (le masque de
     scancode : pas de caractère), puis `e` donne `e` : **aucun caractère composé hors champ**. En mode texte (`SDL_StartTextInput`, rend
     vrai) : `^` puis `e` → `TEXT_INPUT "ê"` ; `^` `^` → `"^"` ; la touche morte et la lettre suivante **ne produisent pas de `KEY_DOWN`**
     (seulement le texte) ; `AltGr + e` → `"€"`, `AltGr + à` → `"@"`, `&` → `"&"`, Maj + `&` → `"1"` ; Entrée et Retour arrière
     arrivent en `KEY_DOWN` (0x0d, 0x08) sans `TEXT_INPUT`. Le `ê` d'un champ de texte passe donc par `TEXT_INPUT`, pas par les touches.
4. **Perte de focus** (une seconde fenêtre prend le focus par `windowfocus`) : SDL envoie les `KEY_UP` des touches tenues (`raw = 0`)
   **puis** `FOCUS_LOST`, puis le `BUTTON up` du bouton tenu **après** `FOCUS_LOST`. C'est bien ce que dit le §2.3 (la fenêtre n'a pas à
   relâcher les boutons, mais peut le faire sans danger). **Réserve** : une touche qui reste physiquement tenue (`keydown` sans `keyup`)
   a continué d'arriver à la fenêtre qui avait perdu le focus, en `KEY_DOWN` avec `repeat = 1` (la répétition X, 45 événements en 3 s) ;
   sous un gestionnaire de fenêtres, la fenêtre n'a plus le focus clavier et ne devrait rien recevoir, mais la fenêtre doit **ignorer
   les touches reçues sans le focus** (état `focused` tenu par `FOCUS_GAINED` / `FOCUS_LOST`) : à faire en S1.2, trois lignes.
5. **GL dans la fenêtre SDL** : `SDL_CreateWindow(..., SDL_WINDOW_OPENGL = 0x2)` + `SDL_GL_CreateContext` réussissent (GLX, llvmpipe :
   `4.6 (Core Profile)` et `4.6 (Compatibility Profile)` selon `SDL_GL_CONTEXT_PROFILE_MASK` ; valeurs des attributs de ce SDL :
   `DOUBLEBUFFER = 5`, `DEPTH_SIZE = 6`, `MULTISAMPLEBUFFERS = 13`, `MULTISAMPLESAMPLES = 14`, `CONTEXT_MAJOR = 17`, `MINOR = 18`,
   `PROFILE_MASK = 20`, profils `CORE = 1`, `COMPATIBILITY = 2` : à lire des en-têtes par `sdl-input-check.sh`, pas à recopier).
   **`GL.create(FunctionProvider)` échoue d'abord** : `IllegalStateException: OpenGL library has already been loaded`, parce que
   l'initialiseur statique de `org.lwjgl.opengl.GL` charge déjà la bibliothèque. **Il faut l'initialisation explicite** (`Configuration.OPENGL_EXPLICIT_INIT.set(true)` avant toute première référence à `GL`) : posée par
   `GlContextLoader` seul (la propriété `-D` ne doit **jamais** être passée, ni par les scripts ni par `play.sh` : avec AWT elle casse le chargement de LWJGL ; revue de S1.4). Avec cela : `GL.create(FunctionProvider)` nourri par
   `SDL_GL_GetProcAddress` (le fournisseur implémente les surcharges `CharSequence`, `ByteBuffer` et `MemorySegment`), puis
   `GL.createCapabilities()` : `OpenGL33 = OpenGL45 = true`, `GL_RENDERER = llvmpipe (LLVM 23.1.5, 256 bits)`, `glClear` bleu (0,25 ;
   0,5 ; 0,75) puis `glReadPixels` → `64,128,191,255` (exact), `SDL_GL_SwapWindow` vrai, `glGetError = 0`. Avec 4 échantillons :
   `GL_SAMPLES = 4`, même relecture. **`SDL_GL_SetSwapInterval(0)` et `(1)` échouent sous Xvfb** (`That operation is not supported`, pas
   d'`GLX_EXT_swap_control`) : l'intervalle est un **repli silencieux** (`DEBUG`, pas `WARN`), et la boucle ne doit pas en dépendre.
6. **Multi-échantillon** : contrairement au §5, **Xvfb et llvmpipe acceptent 4 échantillons sous SDL** (`MULTISAMPLEBUFFERS = 1`,
   `SAMPLES = 4`, en profils Core et Compatibilité) ; 2 est arrondi à 4 par le visuel (relu : 4), 8 passe, **16 et 32 échouent à
   `SDL_CreateWindow`** (`Couldn't find matching GLX visual`) : c'est la fenêtre qui est refusée, pas le contexte, donc le repli à
   1 échantillon (§2.9) est à faire en **recréant la fenêtre** (et non seulement le contexte) avec `MULTISAMPLEBUFFERS = 0`. Un Xvfb
   sans l'extension GLX (`-extension GLX`) refuse **toute** fenêtre `OPENGL` (`GLX is not supported`, avec ou sans échantillons) :
   `smoke.sh` doit le garder actif (c'est le cas par défaut).
7. **Verrouillage du pointeur sous Wayland (labwc)** : **à vérifier à l'essai de l'utilisatrice (S1.6)**, rien n'a été essayé sur sa
   session. La documentation de SDL (`SDL_SetWindowRelativeMouseMode`) dit seulement que le curseur est caché, confiné à la fenêtre, et
   que le mouvement relatif continue au bord ; elle ne nomme ni le protocole ni la cause d'un refus (la fonction rend faux et
   `SDL_GetError` donne la raison). L'issue du §2.3 (`WARN`, jeu au clavier, `SDL_VIDEO_DRIVER=x11` en secours) reste le plan.

**Ce que cela change au design, avant S1.1** : (a) §2.2 : lire l'AltGr par `mod & SDL_KMOD_MODE`, et **ne jamais lire `event.key`**
(`french_numbers` le rend en chiffres), ce que le design faisait déjà ; (b) §2.3 : ignorer le premier `MOTION` après l'entrée en mode
relatif (delta de recentrage) ; (c) §2.9 : l'initialisation explicite de LWJGL obligatoire (posée par `GlContextLoader`, pas par un `-D`), repli à 1 échantillon en recréant la fenêtre,
intervalle d'échange non garanti sous Xvfb ; (d) §2.3 : ignorer les touches reçues hors focus. Rien ne remet en cause S1.1 à S1.4.
**Pour le suivant** : un Xvfb partagé entre sessions peut changer de numéro, vérifier le propriétaire du socket avant d'y envoyer des
touches (`ss -xlp | grep X<n>`) ; `setxkbmap fr` sur Xvfb ne change pas ce que dit `setxkbmap -query`.

### S1.1 : faits

Fait le 2026-12-06 (gale `f03e18d`, `e14e241`, `e6974d3`) : la traduction pure et le crochet de saisie de texte ; rien n'est branché dans `SdlWindow` (S1.2). Tests : `SdlInputTest` (36), `SdlKeysTest` (7),
`WindowTextInputTest` (1), `BackendSeamRatchetTest` vert (aucun `org.lwjgl` hors `render.gl`).

1. **API de `window.sdl.SdlInput`** (publique, sans FFM, un fil) : `new SdlInput(WindowListener, KeyLayout)` ; la fenêtre appelle une méthode par
   événement SDL : `key(scancode, mod, down, repeat)`, `text(String)`, `motion(x, y, xrel, yrel)`, `button(sdlButton, down, x, y)`,
   `wheel(y, mouseX, mouseY)` (le troisième argument du design, `wheel(y)`, est la position du pointeur : `mouse_x`, `mouse_y` de l'événement),
   `enter()`, `leave()`, `focus(boolean)`, plus l'état voulu par la fenêtre : `surface(hauteurPixels, densité)` (à rappeler à chaque
   `PIXEL_SIZE_CHANGED`), `textMode(boolean)` (avec `SDL_StartTextInput` / `SDL_StopTextInput`), `grab(boolean)` (avec
   `SDL_SetWindowRelativeMouseMode` réussi : le premier mouvement suivant est jeté), `modifiers(mod)` (`SDL_GetModState`, avant les événements
   de pointeur). `KeyLayout.keyCode(scancode, mod)` est `SDL_GetKeyFromScancode(scancode, mod, false)` ; `SdlInput` lui passe `mod & KMOD_TYPING`
   (Maj, verrou Maj, AltGr, verrou numérique ; sans Ctrl, Alt ni Méta). `SdlKeys` porte les tables de scancodes et les constantes `KMOD_*`, `SC_*`,
   `KEYCODE_*_MASK` : `S1.2` les vérifie contre les en-têtes (`cc`), comme prévu au §2.1, au lieu de les mettre dans `Sdl`.
2. **Écarts avec le texte du design** : (a) le pavé numérique est traduit à la main, pas par la disposition (SDL3 donne aux touches `KP_*` un keycode
   à masque de scancode, donc sans caractère) : avec le verrou numérique, chiffres, `.` ; sans lui, `End`, flèches, pages, `Origine`, `Inser` et le point
   supprime (`0x7F`) ; `/ * - + = ,` toujours ; (b) Maj droite donne `SHIFT_RIGHT` (AWT donnait `SHIFT_LEFT`), comme le §2.2.1 le disait ;
   (c) la perte de focus relâche aussi les touches tenues (SDL le fait déjà avant `FOCUS_LOST` : rien n'est envoyé deux fois) et remet Maj, Ctrl, Alt
   et Méta à zéro dans le `KeySpecial` ; le relâchement d'un bouton qui arrive après (S1.0, fait 4) est jeté ; (d) la fenêtre est **prise pour
   focalisée au départ** : `SdlWindow` doit appeler `focus(...)` selon `SDL_WINDOW_INPUT_FOCUS` à l'ouverture, et à `FOCUS_GAINED` / `FOCUS_LOST` ;
   (e) la répétition d'une touche qui n'a rien envoyé (un caractère en mode texte) n'envoie rien ; une répétition sans appui vu est jetée.
3. **`getCapsLock` / `getNumLock`** : aucun appelant dans ewol, ege, dementia, eMapFactory, eMapFactoryZeroK (recherche faite, §2.2.6) : l'état du
   verrou à la place de la touche tenue ne change rien pour eux.
4. **Le crochet** : `WindowBackend.textInput(boolean)` (défaut vide) ; `WindowContext` y envoie `keyboardShowThreadGUI` / `keyboardHideThreadGUI`.
   AWT et headless n'écrivent donc plus la ligne `INFO` « keyboardShow: NOT implemented » (le défaut de `GaleContext` n'est plus appelé).
5. **Pour S1.2** : lire `SDL_EVENT_KEY_DOWN` aux décalages du §2.1 et ne jamais passer `event.key` ; `SDL_EVENT_MOUSE_WHEEL` : `y` en flottant (le cumul
   est dans `SdlInput`, pas besoin de `integer_y`) ; pas de `SDL_GetKeyFromScancode` dans les tests (`KeyLayout` est une lambda).

**Revue de S1.1 (2026-12-06, avant S1.2)** : trois corrections dans `SdlInput` (`7fea23e`, `7b17c8c`), chacune avec un test qui échoue sans elle.
(1) **Pavé numérique en mode texte** : `resolve()` rendait `fixedCharacter` avant de regarder le mode texte, et SDL envoie aussi `TEXT_INPUT` : `KP_1` avec
verrou numérique (et `/ * - + =` sans lui) arrivait deux fois (`"11"`). En mode texte et sans accord, seuls les caractères de contrôle (< 0x20, 0x7F : Entrée,
Suppr) restent sur le chemin des touches ; avec Ctrl, Alt ou Méta le caractère reste (pas de texte pour un accord). (2) **Capture sans focus** : les mouvements
sous capture sont jetés tant que la fenêtre n'a pas le focus (SDL suspend la capture : c'est le pointeur du bureau), et `focus(true)` jette le prochain mouvement
quand la capture est active (le saut de recentrage au retour du focus). (3) `grab(true)` sur une capture déjà prise ne réarme plus le jet du premier mouvement.
Lacunes de tests comblées : fraction négative de la molette (`1c648ac`), capture combinée au focus, relâchement sans capture.

### S1.2 : faits

Fait le 2026-12-06 (gale `c74db15`, `4bdffa3`, `5665592`, `6e09b62`) : les entrées de SDL3 branchées dans la fenêtre `sdl`, et les deux scripts. Plein écran,
écrans et densité (autre que la lecture de `SDL_GetWindowPixelDensity` pour les positions) restent à faire : `setFullScreen` et `setMonitor` journalisent encore.

1. **Ce que S1.2 branche** : `SdlWindow.java:179-181` crée `SdlInput` avec `KeyLayout = SDL_GetKeyFromScancode(scancode, mod, false)` (jamais `event.key`), lui
   donne la surface (`:180`, `:275` à chaque `PIXEL_SIZE_CHANGED`) et appelle `focus(flags & SDL_WINDOW_INPUT_FOCUS)` à l'ouverture (`:181`) ;
   `handleInput` (`:307`) lit aux décalages du §2.1 les clavier, texte (UTF-8 copié aussitôt, `Sdl.utf8`), mouvement, boutons, molette, et appelle
   `SDL_GetModState` avant les événements du pointeur ; `enter`, `leave`, `FOCUS_GAINED`, `FOCUS_LOST` (`:279-282`) ; `textInput` (`:416`) :
   `SDL_StartTextInput` / `SDL_StopTextInput` (un échec du démarrage laisse les caractères aux touches, un `WARN`) ; `grabPointer` (`:391`) :
   `SDL_SetWindowRelativeMouseMode`, un refus est un `WARN` avec `SDL_GetError` et `isPointerGrabbed()` reste faux. Les liaisons sont dans `Sdl.java` (`:555-612`),
   les décalages et types d'événements en constantes de `Sdl`, **vérifiés contre les en-têtes par `cc`** (114 constantes, `sdl-input-check.sh` : les décalages du §2.1
   sont exacts ; `windowID` est à 16 dans les six structures lues).
2. **Les deux scripts** (sous `lourd -c`, après `mvn -o test-compile`) : `tools/sdl-input-check.sh` (sans X) : les constantes contre `cc`, puis `SdlInputRun push`
   (21 étapes, Vulkan lavapipe, pilote `offscreen`, de vraies structures par `SDL_PushEvent`) ; `tools/sdl-x11-input-check.sh` : son Xvfb à lui (`-displayfd`,
   `ss -xlp` avant chaque `xdotool` / `setxkbmap`, jamais un autre écran), `setxkbmap fr`, `SdlInputRun x11` sous Vulkan lavapipe (surface Xlib : elle marche),
   un événement témoin F12 après chaque étape (X garde l'ordre : tout ce qui précède est journalisé), 45 vérifications. Les deux passent.
3. **Sondes laissées ouvertes par S1.0, tranchées** :
   - **Pavé numérique en mode texte** : SDL (x11) envoie la touche **et** `TEXT_INPUT` (`KP_1` + verrou numérique → `"1"`, `/` aussi). Sans le correctif de la revue
     (`7fea23e`) le caractère arrivait deux fois ; avec lui une fois (étape « in text mode the keypad arrives once »). Entrée du pavé (`'\n'`) et Suppr restent des touches.
   - **Méta + lettre en mode texte** : SDL (x11) envoie **aussi** `TEXT_INPUT "a"` (comme pour Maj et AltGr) ; **Ctrl + lettre** et **Alt + lettre** n'envoient **aucun**
     texte. La lettre du raccourci arrivait donc deux fois avec Méta : corrigé (`c74db15`) : le texte d'un caractère déjà envoyé par une touche d'accord tenue est jeté.
   - **AltGr, `RALT` ou `MODE`** : cela dépend de la variante. `fr` et `us -variant intl` : `mod = SDL_KMOD_MODE` (0x4000), la touche 108 est `SDL_SCANCODE_MODE`, et la
     troisième couche s'applique (`AltGr + e` → `€` sous `fr`, `é` sous `intl`) ; `us` : la touche 108 est **`RALT`** (0x200), pas de troisième couche (`e`). Dans les trois cas
     la touche arrive à gale comme `ALT_RIGHT` et le `KeySpecial` a `altRight` : `SdlInput.modifiers` lit déjà `RALT | MODE`.
   - **Mouvement sans le focus** : sans capture, le survol continue (`P move` reçus, comme sous AWT). Sous capture, SDL (x11, XInput2) ne donne **aucun** mouvement à la fenêtre
     qui a perdu le focus (rien n'atteint `SdlInput` : la garde `!focused` de la revue ne se déclenche donc pas sur X11, elle couvre les pilotes qui en donnent ; testée en pur).
   - **Recentrage relatif** : **non reproduit**. Sous SDL 3.4.20 x11 (XI2), `SDL_SetWindowRelativeMouseMode(true)` et le retour du focus **n'envoient aucun mouvement de
     recentrage** (pointeur loin du centre, dans un coin, ou hors de la fenêtre) ; le « (540, 350) » de S1.0 (fait 2) venait d'un `xdotool mousemove` **absolu**, dont le delta est
     la téléportation du pointeur. Conséquence : la règle « jeter le premier mouvement après `grab(true)` et après le retour du focus » (S1.1, revue) **jette un vrai mouvement**
     (le journal DEBUG le dit : `Motion dropped ... xrel 10.0 yrel 5.0`) : **un mouvement par prise de capture ET un par retour du focus pendant la capture** (le focus qui revient
     réarme le jet), sans effet de jeu, mais inutile sur X11. Gardée telle quelle (décision de S1.1) ; à retirer, ou à restreindre à un delta aberrant, si l'essai de S1.6 (Wayland, labwc) n'en montre pas non plus. Elle est dans `SdlInput.grab` / `focus` / `motion`.
   - À la fin de la capture SDL **remet le pointeur où il était** et l'envoie comme un `MOUSE_MOTION` absolu (`P move` à la position d'avant la prise), à attendre dans une suite. **Depuis le 2026-12-07 `SdlInput` ne l'envoie plus** (un mouvement sans déplacement : voir « La pause sous SDL : faits »).
4. **Pilote `offscreen`** : `SDL_SetWindowRelativeMouseMode` y échoue (« That operation is not supported ») : `sdl-input-check.sh` saute les deux étapes de capture (loguées
   `skip`) ; le fenêtrage a le focus à l'ouverture (`SDL_WINDOW_INPUT_FOCUS` vrai) ; `SDL_PushEvent` d'un `TEXT_INPUT` garde le pointeur de texte jusqu'au tirage suivant
   (la mémoire doit être celle de SDL, `SDL_strdup`, pas une arène Java : un test qui libère le texte lit des octets au hasard).
5. **Écarts et réserves** : (a) l'événement `enter` de SDL ne porte **pas de position** : depuis les corrections de R4.6i (gale `fd1a073`) `SdlWindow` lit `SDL_GetMouseState` et envoie `enter` à la position réelle du pointeur (sans le focus de la souris : la dernière position vue, et rien avant la première motion) ; l'ancienne règle, la dernière position vue, donnait au survol d'ewol une position périmée (le bord par où le pointeur était sorti) ; sous x11 un `MOUSE_MOTION` suit aussitôt (ewol efface le survol à
   `enter` et le remet au mouvement) ; (b) `NUM_LOCK` : à l'allumage appui et relâchement portent `N`, à l'extinction l'appui porte `N` et le relâchement `-` (le `mod` de SDL
   pour la touche elle-même) ; (c) la touche morte hors d'un champ ne donne rien (S1.0), puis la lettre est elle-même ; (d) `-xrel` d'un delta nul
   donnait `-0.0` (`5665592`) ; (e) `Meta` et `AltGr` du `KeySpecial` sont ceux du `mod` de chaque événement.
6. **Pour S1.3 et la suite** (fait, voir S1.3) : la boucle de `SdlWindow.run` n'avait pas changé (`SDL_WaitEventTimeout` ≤ 10 ms) ; S1.5 peut reprendre `sdl-x11-input-check.sh` pour la recherche de la
   fenêtre (`xdotool search --pid` marche avec `SDL_Vulkan` sur x11 ; `windowfocus` obligatoire sans gestionnaire de fenêtres) ; l'initialisation explicite de LWJGL reste pour S1.4 (faite par `GlContextLoader`).

**Revue de S1.2 (2026-12-06, avant S1.3)** (gale `9bcd0da`, `b185774`, `17b8095`, `1e31532`) : (1) `grabPointer(false)` dont `SDL_SetWindowRelativeMouseMode(false)` échoue ne dit plus rien au
traducteur (avant : le `WARN` puis `input.grab(false)`, la fenêtre se croyait libre alors que SDL gardait la capture) ; un refus dans un sens comme dans l'autre ne change rien ; l'étape
« a grab SDL refused changes nothing » de `SdlInputRun` le vérifie sous `offscreen` (qui refuse). (2) **Bac à sable des deux scripts** : `DBUS_SESSION_BUS_ADDRESS`, `XMODIFIERS`,
`GTK_IM_MODULE`, `QT_IM_MODULE`, `SDL_IM_MODULE` retirés, `XDG_RUNTIME_DIR` vers un dossier vide de la sortie (libdbus trouve aussi le bus à `$XDG_RUNTIME_DIR/bus`),
`SDL_VIDEO_ALLOW_SCREENSAVER=1` (SDL n'appelle pas `SDL_DBus_ScreensaverInhibit`), `LIBGL_ALWAYS_SOFTWARE=1` et `__GLX_VENDOR_LIBRARY_NAME=mesa` pour S1.4 ; sans cela, avec une méthode de
saisie configurée, les étapes de texte passaient par son démon. (3) `xev` n'est plus sous `timeout 60` (le jeu a 300 s : les étapes tardives de focus pouvaient échouer pour rien ; le
nettoyage le tue) et le piège `EXIT` est posé **avant** `Xvfb`. (4) Tests purs : « défocaliser, capturer, refocaliser » jette **un** mouvement ; « relâcher la capture sans focus, refocaliser »
n'en jette aucun ; dans le script x11, un mouvement relatif épuise d'abord le jet de la capture avant `windowfocus`, de sorte que le jet du retour du focus est bien celui qui agit
(`(4, 2)` y est jeté, `(3, 1)` vu). **Risque 3, à regarder à l'essai de S1.6** : la correction du texte de Méta (`c74db15`) jette le `TEXT_INPUT` d'un caractère déjà envoyé par une touche
d'accord tenue ; elle suppose que le texte arrive après la touche et dans le même ordre que sous X11 (xdotool, sans méthode de saisie). Avec une méthode de saisie asynchrone (le texte validé
plus tard, ou sans la touche) ou sous Wayland (l'ordre touche / texte du compositeur), un caractère pourrait arriver deux fois ou pas du tout : à essayer avec un champ de texte, Méta +
lettre et une méthode de saisie sur la session de l'utilisatrice.

### S1.3 : faits

Fait le 2026-12-06 (gale `aa5ca32` réveil, `ee1cf55` cadence, `6175791` latence, `bed36a7` et `a92ce3e` vérifications) : la boucle de la fenêtre SDL a la cadence d'AWT, se réveille sur les actions
postées d'un autre fil, et mesure le délai des entrées. Tests : `SdlLoopTest` (7, horloge factice), `InputLatencyTest` (7), `WindowWakeUpTest` (2), `BackendSeamRatchetTest` vert ; suite complète de gale : 721 tests, 0 échec.

1. **Ce que S1.3 fait.** (a) `SdlLoop` (pur, `SdlLoop.java:70`) : un tour = tous les événements en attente, les actions, `drawFrame`, les actions ; un tour qui **a dessiné** attend le reste du budget
   (`FrameDriver.frameTimeNanos`, `WindowContext` : `1e9 / targetFps`) par tranches de `SDL_WaitEventTimeout` en servant chaque événement, et ses actions, dès qu'il arrive (`runFrame` d'AWT), puis la
   queue sous la milliseconde par un sommeil ; un tour qui n'a rien dessiné attend un événement 10 ms au plus (`IDLE_SLICE_MS`), comme avant. `SdlWindow.run` (`:233`) n'est plus que la source
   d'événements de cette boucle. (b) `WindowBackend.wakeUp()` (défaut vide) : `GaleContext.guiActionQueued` est appelé à chaque entrée dans la file GUI (les trois `postAction*` qui y vont, et
   `stop`) ; `WindowContext` (`:184`) n'appelle la fenêtre que **hors du fil de la boucle** ; `SdlWindow.wakeUp` (`:311`) pousse **un** événement utilisateur (`SDL_RegisterEvents(1)` à l'ouverture, `SDL_PushEvent`), un seul
   pour un nombre quelconque de posts tant que la boucle ne l'a pas lu (`wakePending`), sous un verrou qui le sépare de `close` ; la boucle le lit dans `handle` (`:334`). (c) `InputLatency` : chaque événement
   d'entrée lu est horodaté par SDL (`SDL_GetTicksNS`, décalage 8 vérifié contre les en-têtes : 115 constantes), et à la fin de chaque passage des actions (`SdlWindow.inputsDelivered`, `:283`) le délai est
   enregistré : moyenne, médiane, p99, max sur les 4096 derniers, une ligne `DEBUG` par seconde tant que des entrées arrivent.
2. **Écarts avec le design.** (a) Le budget est en **nanosecondes** : 60 images/s = 16,67 ms, et non les 16 ms entiers d'AWT (62,5 images/s) ; AWT n'est pas touché (`frameTimeNanos` a un défaut en ms). (b) Le délai mesuré va de
   l'horodatage de SDL à la **fin des actions** du tour qui portaient l'entrée, pas à l'intérieur de `onPointer` : au plus la durée des actions de ce tour de plus. (c) `stop()` d'un autre fil réveille aussi la boucle (le
   design ne parlait que des actions). (d) Sous SDL, un tour sans dessin garde l'attente de 10 ms du design ; AWT attendait le budget entier même sans dessin : SDL est plus réactif, pas plus lent.
3. **Chiffres** (llvmpipe/lavapipe, 320x240, `lourd -c`, machine partagée donc dispersés) : **cadence** (avant la revue ci-dessous) : 116 à 120 images en 2 s, **57,5 à 59,7 images/s**, vsync coupé (au lieu d'une boucle à 100 % d'un cœur) ; les deux pilotes,
   `offscreen` et `x11`. **Réveil** (300 actions postées d'un autre fil à une boucle au repos, à des phases aléatoires de l'attente) : `offscreen` **médiane 0,58-0,63 ms, p95 1,1 ms** ; `x11` (le message client sur la
   connexion X) **médiane 0,21-0,25 ms, p95 0,5 ms** ; **sans le réveil** (même mesure, `wakeUp` neutralisé) : médiane **7,4 ms, p95 14,7 ms, max 15,6 ms**. Des blocages de 30 à 50 ms touchent en rafales quelques
   posts de temps à autre (CPU plafonné et partagé : un run `x11` a eu p95 33 ms, max 52 ms ; le p95 n'y est donc que montré, les bornes strictes sont la médiane de 2 ms partout et le p95 de 8 ms sous `offscreen`).
   **Latence d'entrée** (événements poussés, horodatage = instant du push) : 55 entrées, moyenne 1,6-1,9 ms, **médiane 1,3-1,6 ms**, p99 3,3-4,6 ms : c'est le reste du tour (dessin de lavapipe) avant
   le passage des actions, rien de plus.
4. **L'horodatage de SDL sous `x11` n'est pas fiable en absolu.** Médiane 0,25 ms, mais SDL convertit l'heure du serveur X en son horloge avec un décalage calé sur les premiers événements, et les mouvements bruts de la capture
   (XInput2) arrivent avec des horodatages vieux de 7 à 13 s (moyenne 330 ms, max 13 s) alors que les étapes sont servies dans la frame (la barrière F12 le prouve). Ces chiffres-là sont **un artefact de SDL**, pas
   un délai de gale : ils sont imprimés par `sdl-x11-input-check.sh` mais jamais comparés ; la latence se juge sur les événements poussés et, à l'essai de S1.6, sur la ligne `DEBUG` avec la vraie souris.
5. **Intervalle d'échange** : la fenêtre SDL n'a pas encore de contexte GL, il n'y a rien à régler en S1.3. La cadence tient avec le vsync coupé (mesuré). **Avec le vsync de Vulkan (FIFO), la version
   d'origine ne tenait pas** : l'attente du budget s'ajoutait à la présentation bloquante et battait contre l'horloge de l'écran (voir la revue) ; la boucle ne dérive plus et laisse la présentation la
   cadencer quand le budget n'est pas plus long que la période de l'écran. Pour S1.4 : `SDL_GL_SetSwapInterval` échoue sous Xvfb (S1.0, fait 5) : un **repli silencieux** (`DEBUG`), et l'attente du
   budget de `SdlLoop` tient la cadence quand il échoue ; `SdlWindow.vsyncPeriodNanos` ne dit « la présentation cadence » que pour Vulkan avec le vsync : sous GL, il faudra y mettre le **vrai** état de
   l'intervalle d'échange (réussi ou non), pas la demande.
6. **Pour la suite.** Sous le pilote `offscreen` SDL n'a pas d'attente native et sonde par pas de 1 ms : la médiane de 0,6 ms vient de là ; sous `x11` l'attente est celle du descripteur de X. `SdlPaceRun` est une classe de test
   (`org.atriasoft.gale.window.sdl`) qui se sert de `GuiPoster` (même paquet que `GaleContext`, pour atteindre `postActionToGui`) : S1.4 peut la rejouer sous GL en changeant l'API de fenêtre. Le délai d'entrée
   avec la **vraie** souris et le vrai compositeur reste à lire à l'essai de S1.6 (journal `DEBUG` de `SdlWindow`, ligne « Input latency »).

**Revue de S1.3 (2026-12-06)** (gale `1e16cf3`, `b9bb959`, `e0a38fd`, `dff4e10`, `79e2a62`, `5bf1a7a`, `442072e`) : (1) **Dérive de la cadence** : le budget courait depuis le début de chaque tour, donc le retard de
chaque attente (`SDL_WaitEventTimeout`, `parkNanos`) s'ajoutait à la période (57,5 à 59,7 images/s) ; avec le FIFO de Vulkan sur un écran de 60,00 Hz la boucle allait **plus lentement que l'écran** et une
image était montrée deux fois toutes les 0,3 à 3 s (avant S1.3 la boucle était verrouillée sur le vsync). `SdlLoop` planifie maintenant **en absolu** : l'échéance d'une image est la précédente plus le budget ;
une boucle en retard de plus d'un budget repart de l'instant présent (au plus une image de rattrapage, pas de rafale) ; un tour sans dessin défait l'échéance. Mesuré avec `SdlPaceRun` (4 s, `offscreen`
et `x11`, lavapipe) : **59,9 à 60,0 images/s** (240 images en 4003 à 4006 ms) ; sous charge de la machine un run `x11` a eu 46 images/s (un blocage, l'échéance repart de l'instant présent), la borne basse de
la vérification est donc 45. Tests à horloge factice : `SdlLoopTest` (sans dérive sur 600 images avec un retard aléatoire de 0 à 0,9 ms par attente : période moyenne = budget ; image en retard rattrapée
sans décaler la cadence ; arrêt de 200 ms suivi de la cadence sans rafale). (2) **Le vsync cadence la boucle** : quand la présentation bloque sur le vsync (l'application l'a demandé, donc un FIFO ; la fenêtre
n'est pas réduite) et que le budget n'est pas plus long que la période de l'écran (`SDL_GetDisplayForWindow` + `SDL_GetCurrentDisplayMode`, `refresh_rate` à l'offset 20 vérifié contre les en-têtes ; 1 % de
marge pour 59,94 / 60,00), la boucle n'attend plus rien (corrigé à la revue de S1.4 : elle attend un plancher, 1,5 ms avant l'échéance). Un écran plus rapide que le budget (120 Hz pour 60 images/s), une cadence visée plus basse, le vsync coupé, une fenêtre réduite, ou un écran dont SDL ne dit pas la
fréquence (`offscreen` et Xvfb : 0) gardent l'attente du budget. Le **point 5 de S1.3 était faux** pour le vsync, corrigé ci-dessus ; `RUNTIME.md` aussi. Limite : `SdlPaceRun` tourne vsync coupé et
n'a pas d'écran qui dise sa fréquence, la branche « le vsync cadence » n'est donc prouvée que par les tests purs ; elle est à regarder à l'essai de S1.6 avec un vrai écran (cadence mesurée, image doublée). (3) **Réveil
perdu** : `processEventsGui` n'essaie que le verrou ; une action postée par `onPeriod` (qui tient le verrou, sur le fil périodique) consommait le réveil, la boucle trouvait le verrou pris et l'action attendait jusqu'à
10 ms ou la fin du budget. `processPeriodicAsync` réveille de nouveau la boucle après le déverrou quand la file GUI n'est pas vide (`WindowWakeUpTest` : réveil de plus, aucun sans action ; AWT inchangé, son
`wakeUp` est vide). (4) **Bac à sable** : `DBUS_SESSION_BUS_ADDRESS` vide avec `DISPLAY` posé laisse libdbus lancer un `dbus-daemon` sur l'écran Xvfb, qui peut survivre au run ; les deux scripts exportent maintenant
`unix:path=$XDG_RUNTIME_DIR/nobus` (un chemin qui n'existe pas) ; aucun `dbus-daemon` laissé par les runs (`pgrep -u $USER -a dbus-daemon` avant et après). (5) Petites choses : `InputLatency` donne le pire délai de la
**seconde** écoulée (l'artefact de 13 s de SDL sous `x11` ne reste plus dans la ligne `DEBUG`, le pire de tout le run reste dans `Summary.maxMs`) ; `theApplicationEndingDuringTheWaitEndsTheLoop` n'arrête l'application
qu'à l'arrivée de l'événement de l'attente (le test de `paceUntil` est réel) ; `WindowWakeUpTest` : le fil `stopper` et le champ `afterStop` s'appellent `redrawer` et `afterRedraw`.
### S1.4 : faits

Fait le 2026-12-06 (gale `f9c7844` la fenêtre, `bccac75` LWJGL, `78dec10` les scripts, `ab83294` l'intervalle confirmé, `20430f4` les défauts de la façade ; dementia `c51f6263`, un commit d'outil : `REF_WINDOW` de `reference-images.sh`). Suite complète de gale : 736 tests, 0 échec ; les images de référence ont été rejouées sur l'arbre final (dementia `fe1d735e`) : le jeu joue dans la fenêtre SDL sous OpenGL, sur llvmpipe, AWT reste la
fenêtre par défaut de GL (la bascule est S1.7). Tests : `GlPresenterTest` (8, pur), `SdlWindowProviderTest` et `BackendSeamRatchetTest` verts (aucun `org.lwjgl` ni `render.gl` dans `window.sdl`, commentaires compris : le
ratchet lit des lignes).

1. **Le chemin GL.** `window.GlContextSurface extends RenderSurface` (`procAddress(String)`). `SdlWindow.createGlWindow` (`SdlWindow.java:268`) pose les attributs (`:322`) puis fait la fenêtre `SDL_WINDOW_OPENGL | SDL_WINDOW_RESIZABLE`
   et `SDL_GL_CreateContext` (courant sur le fil qui ouvre, celui de `Gale.run`) ; `runWithContext` (`:114`, `makeContextCurrent` `:337`) rend le contexte courant s'il ne l'est pas ; la boucle passe par `GlPresenter`
   (`new GlPresenter`, `:397`), qui règle l'intervalle d'échange avant le dessin quand le réglage de vsync a changé, puis `SDL_GL_SwapWindow` après un dessin ; `close` détruit le contexte avant la fenêtre. Côté `render.gl`,
   `GlBackendProvider.create` (`GlBackendProvider.java:42`) donne à `GlContextLoader.load` (`GlContextLoader.java:150`) la surface quand c'est une `GlContextSurface` : `Configuration.OPENGL_EXPLICIT_INIT`, `GL.create(FunctionProvider)`
   une fois par fenêtre (le fournisseur lit la **dernière** surface chargée, `SDL_GL_GetProcAddress` ; **rendu à LWJGL à la fermeture de la fenêtre**, `GlContextSurface.onClose`, voir la revue), `GL.createCapabilities()` à chaque appareil, puis les défauts que le canevas AWT donne à la façade (couleur d'effacement,
   mélange alpha). `SdlWindowProvider.supports(OPENGL)` est vrai, `defaultFor(OPENGL)` faux, `unavailable(OPENGL)` fait la même sonde que Vulkan (pour S1.7 ; une application GL qui ne nomme pas `sdl` ne la lance jamais).
2. **Attributs.** 8 bits par canal, **alpha 0**, profondeur 24, pochoir 0, double tampon, **profil de compatibilité**, 4 échantillons (`-Dgale.gl.samples=N`, 1 ou moins : aucun). **Écart avec le design (§2.9) : pas d'alpha.** Avec
   `ALPHA_SIZE = 8` (le `GLData` d'AWT le demande) SDL trouve sous Xvfb un visuel à 8 bits d'alpha, alors que la fenêtre AWT n'en a pas (le canevas prend le visuel de l'écran, en profondeur 24) : un mélange y écrit un alpha de
   191 et la case 4 de la grille de `render-api-check.sh` différait de 2048 px (d'au plus 64 en alpha) ; les références d'images de dementia comparent l'alpha. Avec `ALPHA_SIZE = 0` : 0 px. Le journal dit ce que SDL a donné
   (`SDL OpenGL context: N samples, A alpha bits, D depth bits`).
3. **Multi-échantillon.** Confirmé (S1.0, fait 6) : Xvfb + llvmpipe donnent **4 échantillons à SDL** là où le canevas d'AWT n'en a qu'1 ; les images de référence (1 échantillon) ne tiennent donc qu'avec `-Dgale.gl.samples=1`
   (le défaut de `REF_GL_SAMPLES` et de `GALE_GL_SAMPLES` des scripts). Avec 4 : `menu` 57 px (d'au plus 44 niveaux), `night_fog_msaa` 52 px (118), `village_day` **32 641 px** (218), contre les références, tolérance 0 ; la case 3 de
   la grille de `render-api-check.sh` 113 px. Sur un vrai écran AWT et SDL demandent tous deux 4. **Le repli recrée la fenêtre** : 16 échantillons (refusés par Xvfb : `Couldn't find matching GLX visual`) → `SDL_CreateWindow` échoue, la
   seconde tentative sans échantillon fait une nouvelle fenêtre, une ligne `INFO` (`it is made again with 1 sample`), prouvé par `GALE_GL_SAMPLES=16 tools/render-api-check.sh --window sdl` (0 px aussi). Un échec de `SDL_GL_CreateContext` détruit la
   fenêtre avant l'essai suivant.
4. **Intervalle d'échange.** Depuis la revue de S1.3 la boucle ne s'attend plus (au plancher de 1,5 ms près, voir la revue de S1.4) quand la présentation bloque sur le vsync (`SdlWindow.vsyncPeriodNanos`) : sous GL ce n'est vrai que si `SDL_GL_SetSwapInterval(1)` a réussi **et** que `SDL_GL_GetSwapInterval` relit 1 (`GlPresenter.blocking`, `GlPresenterTest`) ; sinon 0 et la boucle se cadence elle-même. Silencieux : `SDL_GL_SetSwapInterval` échoue sous Xvfb (`That operation is not supported`), une ligne `DEBUG` par valeur essayée, jamais de `WARN` ; l'attente du budget de `SdlLoop` tient la cadence
   (120 images en 2 s sous GL, 59,9 images/s sous x11, comme sous Vulkan, S1.3). Essayé une fois par valeur (comme `GlAwtSurface`), remis à zéro quand le contexte change. `GlSwapInterval` (GLX de LWJGL) n'est pas utilisé ici.
5. **`explicitInit`.** `GlContextLoader` met `Configuration.OPENGL_EXPLICIT_INIT` avant toute référence à `GL` et, si la classe a déjà chargé la bibliothèque de la plate-forme, la détruit avant `GL.create(FunctionProvider)`. La propriété
   `-Dorg.lwjgl.opengl.explicitInit=true` n'est **donnée par aucun script** (la première version de S1.4 la passait ; retirée à la revue de S1.4) : le chargeur la pose lui-même, sur le seul chemin d'une fenêtre qui fait son contexte (`GlContextSurface`) ; avec AWT, passée en ligne de commande, le canevas de lwjgl3-awt appelle `GL.createCapabilities()` sans `GL.create` et échoue. `play.sh`, `smoke.sh`
   et `headless.sh` de dementia ne la reçoivent pas non plus. Le fournisseur de LWJGL 3.3.3 n'a que `getFunctionAddress(ByteBuffer)` et la surcharge `CharSequence`
   (pas celle de `MemorySegment` que S1.0 citait).
6. **Preuves.**
   - **Images de référence de dementia sous la fenêtre SDL** (`REF_WINDOW=sdl REF_FUZZ=0 REF_MAX_PIXELS=0 tools/reference-images.sh compare`, Xvfb à soi, llvmpipe, x11, 1 échantillon, dementia `fe1d735e`, gale `ab83294`) : `village_day`, `night_fog`, `menu`,
     `range`, `range_impacts`, `night_fog_msaa`, **`scope`, `underwater`** : **8 scènes à 0 px, 0 niveau**, contre les références committées (faites sous AWT). La taille de la surface est celle d'AWT (le 0 px le prouve).
     La même commande sous AWT donne aussi 0 px aux 6 images des 6 scènes d'alors (comparées à la main pour `night_fog` et `range`), mais **deux de ces six parties AWT ne se sont pas terminées d'elles-mêmes** (`night_fog` et `range` :
     la JVM ne sort pas après `Gale exits (code 0)`, tuée par `timeout` : statut 137 ; corrigé depuis par `e2e3e9d`) ; sous SDL les huit se terminent seules.
   - `tools/render-api-check.sh --window sdl` : les deux passages de l'API en fenêtre SDL égaux au pixel à la grille de la façade d'AWT hors case 7, deux fois ; `GALE_GL_SAMPLES=16` idem (repli) ; `4` : 113 px (case 3), voir le fait 3.
   - `tools/sdl-x11-input-check.sh --backend gl` : les 47 étapes (disposition AZERTY, touches mortes, souris relative, focus) et `SdlPaceRun` sous x11 passent **sous OpenGL** comme sous Vulkan, 4 échantillons.
7. **Ce qui reste.** Le jeu ne lance pas encore la fenêtre SDL de lui-même (S1.5 : `SMOKE_WINDOW`, `-Djava.awt.headless=true`, sans `explicitInit` dans les scripts ; S1.7 : la préférence). Les images de référence sous SDL se jouent avec
   `REF_WINDOW=sdl` (un script d'outil de dementia, sans toucher au jeu). `GlSwapInterval` reste pour AWT. Rien de ce lot ne change les pixels d'AWT.

**Revue de S1.4 (2026-12-06)** (gale `4d448eb`, `b391ead`, `e946fd8`, `087bd04` et ce commit de doc ; dementia `d04839e1`, `8db36419`) : (1) **Bac à sable D-Bus** : `render-api-check.sh --window sdl` et `reference-images.sh`
(`REF_WINDOW=sdl`) ne faisaient que `unset DBUS_SESSION_BUS_ADDRESS` : avec `DISPLAY` posé libdbus peut lancer un `dbus-daemon` sur l'écran Xvfb. Ils exportent maintenant `unix:path=$XDG_RUNTIME_DIR/nobus` dans un
`XDG_RUNTIME_DIR` vide, comme `sdl-input-check.sh` et `sdl-x11-input-check.sh` ; `vk-swapchain-check.sh` et `vk-fallback-check.sh` (SDL `offscreen`, sans `DISPLAY`) reçoivent le même bloc ; tous les scripts de gale et de
dementia qui lancent SDL ont été balayés. `pgrep -u $USER -a dbus-daemon` : aucun avant, aucun après chaque script. (2) **Vsync confirmé par le contexte, pas prouvé** : sur GLX `SDL_GL_GetSwapInterval` rend la valeur demandée
même quand le pilote la passe outre (Mesa `vblank_mode=0`, NVIDIA `__GL_SYNC_TO_VBLANK=0`, un compositeur) : la boucle sautait son attente et tournait à 100 % d'un cœur. **Décision D9** : quand la présentation est dite
bloquer (OpenGL comme Vulkan), `SdlLoop` attend quand même jusqu'à **1,5 ms avant l'échéance** (`VSYNC_FLOOR_NANOS`) ; un échange qui bloque vraiment a déjà dépassé ce plancher (aucune attente par-dessus : chaque image est
montrée au tout prochain blanc, essayé à 60,00, 59,94 et 50 Hz, trois phases du premier blanc, dessin de 2 et de 12 ms, 600 images), un échange qui rend la main tout de suite est cadencé à la cible (échéance absolue : 59,9 images/s
mesurées vsync coupé, `SdlPaceRun`). Tests à horloge factice dans `SdlLoopTest` (13). Limite : un écran un peu plus rapide que la cible (60,01 Hz pour 60 images/s) laisse la boucle prendre 1,5 ms d'avance en des
milliers d'images, après quoi elle attend et bat contre le blanc (une image doublée toutes les quelques minutes) ; à regarder à l'essai de S1.6. (3) **État global du chargeur** : après la fermeture d'une fenêtre SDL
GL, une fenêtre AWT GL du même JVM recevait le fournisseur de la fenêtre fermée (`createCapabilities` échouait) et un appel GL perdu sautait dans une `libGL` déchargée. `GlContextSurface.onClose` (nouveau) fait
appeler le chargeur à la fermeture, avant la destruction du contexte : `GL.setCapabilities(null)` (du fil de la boucle), `GL.destroy()`, état remis à zéro (`created`, la référence à la surface), propriété
`org.lwjgl.opengl.explicitInit` remise comme elle était et la bibliothèque de la plate-forme rechargée (`GL.create()`, un échec est ignoré), comme l'initialisation de LWJGL l'aurait laissée sans fenêtre SDL ; une autre
fenêtre qui a repris les liaisons les garde. `GlContextLoader` porte l'état dans une couture (`GlContextLoader.Lwjgl`) : `GlContextLoaderTest` (9, sans écran ni `libGL`). Le chargeur pose seul la propriété, et seulement sur le chemin
d'une `GlContextSurface` : **plus aucun script ni document ne prescrit `-Dorg.lwjgl.opengl.explicitInit=true`** (`render-api-check.sh`, `sdl-x11-input-check.sh`, `reference-images.sh`, `CLAUDE.md`, `RUNTIME.md`, ce document) ;
les 8 scènes de dementia comparent à 0 px sans elle. Pas de test avec une vraie fenêtre AWT après une fenêtre SDL dans un même JVM (Swing sans affichage) : à regarder avec S1.7, qui peut les mêler. (4) Petites choses :
les lignes du fait 1 de S1.4 sont les vraies (`createGlWindow` `:268`, `glAttributes` `:322`, `runWithContext` `:114`, `makeContextCurrent` `:337`, `new GlPresenter` `:397`, relues après les modifications de la revue) ;
`GlPresenterTest` a 8 tests, pas 6 ; `SdlWindow.glSamples(String)` est testable (`SdlWindowGlSamplesTest` : « 1 » donne 0, « abc » 4, « 16 » 16). Preuves de la revue : `sdl-input-check.sh`,
`sdl-x11-input-check.sh` (59,9 images/s), `sdl-x11-input-check.sh --backend gl` (59,1 images/s), `vk-swapchain-check.sh`, `vk-fallback-check.sh`, `render-api-check.sh --window sdl` : tous verts ; `reference-images.sh compare` sous
`REF_WINDOW=sdl` : **8 scènes à 0 px, 0 niveau** ; sous AWT, `night_fog` à 0 px et la JVM sort d'elle-même (statut 0, correctif `e2e3e9d`).

### S1.5 : faits

Fait le 2026-12-06 (dementia `4382c3dd`, un commit d'outils ; gale : ce commit de doc). Aucun code Java touché : `HumanControllerTest` (26), `AutoRepeatFilterTest` (8), `KeyPressFilterTest` (6) et `ObserverDeterminismTest` (2) verts, inchangés.
Vérifié sur gale `819c9ba`, dementia `8db36419` puis `4382c3dd`, Xvfb à soi (`-displayfd`), llvmpipe, `lourd -c`.

1. **Ce que S1.5 ajoute à `tools/smoke.sh`** (variables d'environnement) : `SMOKE_WINDOW=awt|sdl` (défaut `awt`) ; `sdl` donne `-Dgale.window=sdl -Dgale.backend=gl -Djava.awt.headless=true -Dgale.gl.samples=1`
   (`SMOKE_GL_SAMPLES`), `SDL_VIDEO_DRIVER=x11`, `SDL_VIDEO_ALLOW_SCREENSAVER=1`, le bac à sable de la revue de S1.3 (`XMODIFIERS`, `GTK_IM_MODULE`, `QT_IM_MODULE`, `SDL_IM_MODULE` retirés ; `XDG_RUNTIME_DIR` vers un
   dossier vide de la sortie ; `DBUS_SESSION_BUS_ADDRESS=unix:path=$XDG_RUNTIME_DIR/nobus` ; `__EGL_VENDOR_LIBRARY_FILENAMES` vers `50_mesa.json`), jamais `explicitInit`. `SMOKE_XKB=fr` : `setxkbmap -display` sur son Xvfb avant le lancement du jeu.
   Pour les deux fenêtres (revue de S1.5 : le bac à sable D-Bus/IME aussi) : `LIBGL_ALWAYS_SOFTWARE=1`, `__GLX_VENDOR_LIBRARY_NAME=mesa`, `GALLIUM_DRIVER=llvmpipe` ; `xdotool` et `setxkbmap` ne parlent qu'après `ss -xlp` (le socket du display est celui de **son** Xvfb, jamais :99 ni :101),
   le contrôle est refait avant chaque appel. La recherche de la fenêtre (`xdotool search --onlyvisible --pid`), le déplacement et le clic de focus **n'ont pas changé** : `_NET_WM_PID` de SDL suffit.
2. **Nouveaux pas** de `smoke.sh` : `state=NAME` (écrit `/api/state` dans `OUTDIR/NAME.json`, réessaie 15 s), `ready` (attend que le match tourne : 30 ticks, 90 s au plus, puis compte le temps des pas suivants à partir de là),
   `ticks=N` (attend N ticks de plus, 120 s au plus), `sleep=S`, et `SMOKE_WATCHDOG=SECONDES` (entier au-dessus de 0, sinon sortie 2 ; `sleep=S` est raccourci pour ne pas dépasser le chien de garde ; `ready` et `ticks` comptent à l'horloge). Raison : sous llvmpipe le jeu dessine **4 à 5 images par seconde** (mesuré : `FPS : 4.9 drawn`) et la simulation, qui avance
   par pas de 1/60 s, retarde sur l'horloge ; une clé ou un mouvement n'agit qu'au tick suivant. Avec des temps fixes, une marche de 3 s donnait de 0 à 18 m, l'API n'était pas prête à 14 s et un changement d'arme arrivait un pas trop tard
   (observé sous AWT comme sous SDL). Les temps de `reference-images.sh` ne sont pas touchés.
3. **`tools/smoke-inputs.sh OUTDIR [awt|sdl|both]`** : le scénario du §3.4 dans le champ d'entraînement (`--mode=training --keys=azerty --debug-api`, `SMOKE_XKB=fr`) : `z` tenu (marche), la souris (`-40,0` quatre fois, `0,20` deux fois), la molette
   (bas, bas, haut), `é` puis `&` (emplacements 2 et 1, qui sont des catégories d'armes du jeu et non l'ordre de la molette ; le jeu lit les touches par le caractère de la disposition), Échap deux fois (pause, reprise), un instantané de `/api/state` après chaque pas, jq pour la lecture. Un contrôle par ligne
   (relations, jamais un nom d'arme : l'arme change, revient, la pause est vraie puis fausse), puis, avec `both`, **la comparaison des deux fenêtres** : à chaque instantané l'arme et la pause **égales**, le lacet à **0,21 rad**
   (un mouvement de 40 px) près, le tangage à **0,11 rad** (un mouvement de 20 px), la marche (des mètres le long de la visée) à 25 % près ; chaque fenêtre seule doit tourner d'au moins deux des quatre mouvements (lacet sous -0,35) et baisser la vue de 0,05 à 0,25 rad. Dix instantanés ; sur les trois passages faits avec les pas d'attente, un a échoué sur le tangage d'AWT (point 4), d'où la tolérance. Revue de S1.5 : `é` avant `&` est l'ordre qui prouve les deux touches (de l'arme que la molette laisse, `é` donne le pistolet, `&` revient à la première arme ; une touche ignorée fait échouer son contrôle), le port de l'API est celui du jeu du script (`--debug-api=0`, trouvé par `ss -tlnp`), l'isolement D-Bus/IME vaut aussi pour AWT.
   Dernier passage : **les dix instantanés identiques** (armes, pause, lacet -0,6, tangage 0,2) ; marche 16,3 m sous AWT, 16,6 m sous SDL (passage de la revue ; 17,1 et 16,5 m au passage précédent) ; aucune exception dans les deux `game.log`.
4. **Écarts AWT / SDL trouvés** (le jeu est le même, les entrées pas) : (a) **le robot d'AWT perd parfois un mouvement relatif** de `xdotool` (il ramène le pointeur au centre et peut devancer la commande suivante, le « premier `move=` » de `RUN.md`) :
   un passage a donné un tangage de 0,1 sous AWT contre 0,2 sous SDL, d'où la tolérance d'un mouvement ; sous SDL le mode relatif donne chaque mouvement. (b) **4 mouvements de 40 px faisaient 3 tours de 0,2 rad (lacet -0,6) sous les deux fenêtres, au passage de la revue (avant l'amorçage de 1 px de la section suivante, qui rend les 4 tours : -0,8)** :
   le premier est jeté (la règle « premier mouvement après la capture » de S1.1, **mesurée ici sous SDL**, le journal DEBUG dit `Motion dropped, the recentring of the pointer`) ; à revoir à S1.6 avec la vraie souris
   (la règle de S1.1 est à retirer si labwc ne recentre pas). (c) **Un mouvement vers la droite n'était pas essayé par le scénario de S1.5** (il ne tournait qu'à gauche) ; la cause avancée (la capture envoie `(-xrel, +yrel)`, une position négative qu'ewol laisserait hors du widget) n'était qu'une hypothèse, établie ensuite par la section « AWT jette le premier mouvement de la capture » ci-dessous, qui corrige et prouve les quatre sens.
5. **Captures d'écran, AWT contre SDL** (menu, « New Game » dans le menu, laboratoire avec `t` : `smoke.sh` complet 1280x720, `compare -fuzz 2 %`) : menu et partie **0 px**, laboratoire 86 px de 921 600 (une animation, pas la fenêtre). Les captures de `reference-images.sh`
   (6 puis 8 scènes à 0 px, S1.4) restent la preuve des pixels ; ici seulement « même écran ». Le laboratoire (`--lab`) joue sous SDL comme sous AWT.
6. **Hors de la fenêtre** : `pgrep -u $USER dbus-daemon` : aucun avant, aucun après chaque passage. Un `SMOKE_WINDOW=foo` sort en 2 avant de lancer quoi que ce soit.
7. **Pour S1.6 et S1.7** (S1.7 l'a fait, voir sa section plus bas : `SMOKE_WINDOW` vaut `sdl` par défaut) : `SMOKE_WINDOW` reste `awt` par défaut (la bascule est S1.7 : alors `smoke.sh` donnera `sdl` par défaut et `--window=awt` ici `SMOKE_WINDOW=awt`) ; `reference-images.sh` garde son `REF_WINDOW`. Pour R6.10 (`vulkan` + `sdl`) : `SMOKE_WINDOW`
   ne sait que GL (`-Dgale.backend=gl`) ; un `SMOKE_BACKEND` serait l'étape suivante.

### AWT jette le premier mouvement de la capture : faits

Fait le 2026-12-06 (gale : le commit `[FIX]` de ce correctif ; dementia : `AimGrab`, qui envoie chaque mouvement de la visée à la vue d'ewol). Sous AWT, le premier mouvement qui suit `grabPointer(true)` était le saut du pointeur jusqu'au centre de la fenêtre
(le `Robot` recentre après chaque mouvement) : le jeu tournait d'un coup de la distance du pointeur au centre (`dementia/doc/RUN.md`). Ce saut était **caché** par un défaut d'ewol, depuis `05040c8` : une position négative ne touche aucun widget, donc
**ni le saut, ni un mouvement vers la droite ou vers le haut n'arrivait** à la visée ; dementia contourne ce défaut (la vue prend la capture, `AimGrab`) et les mouvements arrivent tous, le saut aussi : il fallait donc le jeter.
1. **La règle, la même qu'`SdlInput`** : un mouvement jeté **par prise de capture** et **par retour du focus pendant la capture** (`window.awt.GrabbedMotion`, pur : `grab(status)`, `focusGained()`, `dropsMotion()`). `grab(true)` sur une capture déjà prise ne réarme rien ;
   `grab(false)` désarme un jet pas encore dépensé. Le robot recentre quand même le pointeur, le mouvement jeté ne met pas à jour `cursorPos` ; le mouvement qui tombe pile au centre (l'écho du robot) reste ignoré et **ne dépense pas** le jet. `AwtWindow` écoute `focusGained` de la surface.
2. **Tests** : `GrabbedMotionTest` (6, purs : un jet par prise, rien sans capture, capture déjà prise, deux prises, relâchement, retour du focus). La partie AWT (`Robot`, `MouseEvent`) ne se teste pas sans écran : elle est prouvée par `dementia/tools/smoke-inputs.sh` (gauche, droite, bas, haut, sous AWT et sous SDL).
3. **Mesuré** (`dementia/tools/smoke-inputs.sh OUT both`, Xvfb à soi, llvmpipe, `lourd -c`) : le mouvement d'amorçage de 1 px qui suit le clic de capture est jeté sous AWT comme sous SDL (lacet et tangage inchangés ; sans le jet, AWT donnait un lacet de 3,08 et un tangage de -1,41
   d'un coup, le saut du pointeur au centre) ; puis quatre mouvements de 40 px à gauche donnent un lacet de -0,8, quatre à droite +0,8, deux de 20 px en bas un tangage de +0,2, en haut -0,2 : **les quatre directions se valent, et les deux fenêtres donnent les mêmes valeurs**
   (lacet et tangage égaux à chaque instantané). Dans ce passage, une fois le premier mouvement jeté, aucun mouvement ne se perd (le point 4 (b) de S1.5 comptait ce premier jet) ; le point 4 (c) est traité côté dementia (`AimGrab`).

### Revue de l'AWT jeté : faits

Fait le 2026-12-06, après la revue du correctif ci-dessus.
1. **Entrée et sortie sous la capture** : `AwtWindow.mouseEntered/mouseExited` et `SdlInput.enter/leave` envoyaient `KeyStatus.enter/leave` avec une position absolue ; ewol en fait `input.motion(pos)`, que la vue de la visée lit comme un delta. Sous AWT, un geste rapide quitte le canevas avant que le `Robot` recentre : un lacet d'environ 6 rad d'un coup. Le `leave` d'ewol relâche aussi sa capture des événements. **Rien n'est envoyé tant que la capture est prise** (`GrabbedMotion.crossing`, `SdlInput.grabbed`) : la visée ne bouge jamais de plus que le mouvement réel. Tests : `GrabbedMotionTest.anExitOutsideTheCanvasWhileGrabbed...`, `SdlInputTest.underTheGrabTheEnterAndLeaveEvents...`.
2. **Demi-pixel (AWT, plus ancien)** : le centre était un flottant (`width / 2.0f`) mais le `Robot` allait à son `(int)` : sur une taille impaire, les mouvements à gauche et en haut comptaient 0,5 px de plus, ceux à droite et en bas 0,5 px de moins. Un seul centre entier (`GrabbedMotion.centre`) sert au delta, au test de l'écho et à `mouseMove`. Test : `onAnOddSizeTheMovesToTheFourSidesAreExactlySymmetric` (±1 et ±4 px, taille impaire).
3. **Sans focus** : AWT ignore les mouvements d'une fenêtre capturée sans le focus (sans recentrer le pointeur du bureau), comme `SdlInput.motion`. Test : `anUnfocusedGrabbedWindowIgnoresTheMotions...`.
4. **Fils** : tout (événements, focus, capture postée par le contexte) tourne sur le fil des événements d'AWT (EDT) ; il n'y a pas de « fil d'entrée » distinct du fil de l'application, l'état de `GrabbedMotion` n'est donc plus atomique.

### La pause sous SDL : faits

Fait le 2026-12-07 (gale `6b82a6e`). La scène `pause` de dementia (R4.2a, dementia `dc66f2fd`) différait de **15 418 px** (au plus 148 niveaux) sous `REF_WINDOW=sdl`, contre 0 px sous AWT et 0 px pour les 8 autres scènes sous SDL,
déjà sur ewol `30b7d17`, avant R4.2c (`RENDER_R4_EWOL.md`, filets de R4.2c). Vérifié sur gale `285a0f0` + le correctif, ewol `01c8d4c`, dementia `6eeb8efc`, Xvfb à soi (`-displayfd`, contrôlé par `ss -xlp`), llvmpipe, `lourd -c`.
1. **Où.** Seulement dans les lignes du menu de la pause : boîte de 330x123 px en (314, 187), de « Resume [Esc] » à « Restart [R] ». Sous SDL **« Restart [R] » est survolée et porte le curseur du menu** (cadre doré),
   « Resume [Esc] » l'a perdu ; ailleurs 0 px (vue 3D, voile, fond flouté, textes, HUD). Ni taille, ni DPI, ni horloge : la pause s'ouvre à l'image 15 et la photo est prise après 40 images sous les deux fenêtres (`CaptureRun`),
   la fenêtre fait 960x540 des deux côtés.
2. **Cause : un mouvement que personne n'a fait.** La pause rend la capture du pointeur (`AimGrab.paused(true)`, puis `SdlWindow.grabPointer(false)` → `SDL_SetWindowRelativeMouseMode(false)`). SDL remet alors le pointeur
   là où il le croit (`SDL_PerformWarpMouseInWindow` : la position d'avant la prise plus les mouvements relatifs depuis) et l'annonce par un `MOUSE_MOTION` **sans déplacement** (`xrel = yrel = 0`). `SdlInput.motion` l'envoyait
   comme un `move 0` : ewol survole ce qui est sous le pointeur, et dans un menu de dementia un survol **déplace le curseur du menu** (`MenuPageView` : `onHoverEnter` → `page.select`). Sous Xvfb, sans souris, ce point est
   (400, 300), le centre de la première fenêtre de 800x600, que le passage à 960x540 laisse sur « Restart ». AWT n'envoie rien quand sa capture finit (§1.2 : le retour au centre n'envoie rien) : la ligne du clavier,
   « Resume », reste. Preuve par un journal temporaire (non commité) de `SdlWindow` : `grabPointer(false)` (une action postée, servie par `GaleContext.processEventsGui`), puis aussitôt `motion x 400.0 y 300.0 xrel 0.0 yrel 0.0 grabbed false` ;
   le seul autre mouvement de la partie est celui de l'ouverture de la fenêtre, au même point. Le fait 3 de S1.2 avait vu ce mouvement (« à la fin de la capture SDL remet le pointeur où il était ») et `sdl-x11-input-check.sh` l'attendait.
3. **Correctif (gale `6b82a6e`).** `SdlInput.grab(false)` arme `releaseWarp` ; le premier mouvement qui suit, **s'il ne bouge pas**, ne fait que poser la position du pointeur (`cursor`, pour `enter`/`leave`) et n'envoie rien
   (une ligne `DEBUG` : `Motion dropped, the warp of the pointer that ends the grab`) ; un vrai mouvement passe et désarme. Armé à chaque relâchement, focus ou non : au pire un mouvement nul de plus est jeté, sans effet.
   Tests : `SdlInputTest` (3 nouveaux, 54) ; `sdl-x11-input-check.sh` : les trois étapes qui attendaient le mouvement de fin de capture (`P move 0 53.0,168.0`, `10.0,232.0`, `125.0,120.0`) n'attendent plus rien, et
   le journal montre les trois mouvements jetés, chacun à `xrel = yrel = 0`. Ni dementia ni ewol ne changent ; aucune image de référence n'est réenregistrée, rien ne change sous AWT.
4. **Preuves.** `REF_FUZZ=0 REF_MAX_PIXELS=0 tools/reference-images.sh compare` : **9 scènes à 0 px, 0 niveau sous `REF_WINDOW=sdl`**, et 9 à 0 px sous AWT ; `sdl-x11-input-check.sh` tout vert sous Vulkan et sous
   `--backend gl` ; suite complète de gale : 827 tests, 0 échec (1 ignoré).
5. **Pour l'essai de S1.6.** Sans le correctif, à Échap, **sans toucher la souris**, la ligne de la pause sous la position que SDL a gardée (celle d'avant la prise plus les mouvements de la visée) aurait été surlignée et aurait
   pris le curseur du menu : Échap puis Entrée aurait lancé cette ligne (« Restart », « Quit »…) au lieu de « Resume ». Pas à chaque fois : seulement quand ce point tombe sur une ligne. Mesuré sous x11 seulement ; sous
   Wayland (labwc) ce mouvement n'a pas été observé : à regarder à l'essai (la ligne `DEBUG` dit quand il est jeté ; un mouvement de fin de capture qui bouge passerait encore).

### L'essai SDL + OpenGL du 2026-12-12 : la visée morte : faits

Fait le 2026-12-12 (gale `e35e5a5` vérification, `22cc258` correctif, `be19a6c` traces). L'essai à la main de l'utilisatrice (`JAVA_TOOL_OPTIONS="-Dgale.window=sdl" dementia/tools/play.sh --no-build --keys=azerty` :
Framework, AMD Phoenix, Arch, labwc, **XWayland** : SDL 3.4.20 a pris le pilote `x11`) : « quand je commence par avancer, la souris ne marche plus ; si je bouge d'abord la souris, puis j'avance, les deux marchent ».
Sous AWT, jamais vu. Vérifié sur gale `0449168` + ces commits, dementia `6288fa71`, Xvfb à soi (`-displayfd`, `ss -xlp`), llvmpipe, `lourd -c` ; sources de SDL `release-3.4.20` lues.
1. **Ce que dit son journal** (`dementia.log`, DEBUG, 09:56-09:58). Le compteur de la ligne `Input latency` compte les événements d'entrée qui passent le filtre de fenêtre de `SdlWindow.handleInput`. Après la reprise de
   09:58:17.7 : 60 entrées en 1,1 s, puis 41 en 2,5 s, **2 en 1,8 s**, 39 en 4,9 s ; le flot normal (90 à 120 par seconde, souris en mouvement) ne revient qu'après un nouveau « Motion dropped, the recentring » à 09:58:27.4, sans
   relâchement journalisé entre les deux (une capture reprise ou un focus revenu). Aucune ligne « Motion ignored, grabbed without focus ». Pendant les trous, **les mouvements n'atteignaient pas `SdlInput`** : la perte est
   sous le traducteur (SDL, XWayland, ou le filtre de fenêtre), pas dans ewol ni dans dementia. Sous XWayland non plus, le premier mouvement de chaque prise n'est pas un recentrage : (0, 1), (-11, 18), (-6, 18), (-12, 4), (43, -1),
   de vrais mouvements jetés (le jet de S1.2, fait 3, reste à trancher ; il n'est pas en cause : il ne jette qu'un mouvement).
2. **Le traducteur.** Une touche n'arme ni ne garde rien : `SdlInput.key` ne touche ni `dropNextMotion` ni `releaseWarp` ; seuls `grab(true)` et `focus(true)` sous capture arment le jet, le premier mouvement le consomme.
3. **Pas reproduit sous Xvfb.** Ni dans gale (étape de `sdl-x11-input-check.sh`, `e35e5a5` : prise, `z` tapée, puis tenue pendant que la souris bouge, avant tout mouvement : le premier mouvement est jeté, les autres
   passent), ni dans le jeu (`smoke.sh --window=sdl`, sans clic ni mouvement d'amorce : `z` tenue 150 ticks d'abord, 17 m parcourus, puis quatre fois -40 px : lacet -0,6, trois mouvements comptés, le premier jeté).
   Ce qui diffère sous XWayland : le pointeur est au compositeur ; la prise confinée de SDL avec le curseur caché devient un verrou (`zwp_pointer_constraints`, émulateur de warp de XWayland), les mouvements bruts viennent
   du périphérique `xwayland-relative-pointer`, et un `wl_pointer.leave` du compositeur fait sortir le pointeur X de la fenêtre. Rien de cela n'existe sous Xvfb ; un compositeur sans tête n'a pas été lancé (hors du cadre de l'essai).
4. **Ce que fait SDL 3.4.20 quand il perd sa souris.** En mode relatif il envoie les mouvements bruts à la fenêtre du focus clavier, mais **les nomme d'après son focus souris** (`SDL_x11xinput2.c:139-140`, `SDL_mouse.c:835`) ;
   ce focus, son pilote x11 l'efface sur un `LeaveNotify` de mode `NotifyNormal` **même en mode relatif** (`SDL_x11events.c:1539-1567`). Les mouvements arrivent alors avec `windowID = 0` et `SdlWindow.handleInput` les
   jetait tous ; les boutons aussi sont perdus, dans SDL même (il ignore le bouton d'un périphérique pour une fenêtre qui n'est pas son focus souris, `SDL_x11xinput2.c:683-690`), et il montre son curseur par défaut
   (`SDL_RedrawCursor`, `SDL_mouse.c:1800-1813`). Les touches gardent leur fenêtre (focus clavier). Le focus souris revient par un `EnterNotify`, le retour du focus clavier, le mode relatif remis, ou un cran de molette
   (`SDL_SendMouseWheel`, `SDL_mouse.c:1036-1039`). Montré sous Xvfb avec `SDL_EVENT_LOGGING=2` et un `LeaveNotify` envoyé à la fenêtre pendant la capture : `WINDOW_MOUSE_LEAVE`, puis `MOUSE_MOTION windowid=0`, le clic
   n'arrive pas, rien jusqu'au relâchement : la souris morte, les touches vivantes, **exactement le symptôme**.
5. **Ce qui n'est pas prouvé.** Tant que la prise X de SDL tient (`XGrabPointer`, `owner_events` faux, sans `LeaveWindowMask`), le serveur X ne lui livre pas de `LeaveNotify` : pour que ce chemin joue sous XWayland, la
   prise doit être perdue ou pas encore prise, et ce que la touche y fait n'est pas établi. Seconde hypothèse : XWayland cesse d'envoyer les mouvements bruts (le verrou du compositeur) ; gale n'y peut rien. L'essai suivant tranche (fait 7).
6. **Correctif (`22cc258`).** Sous capture, un événement de souris (mouvement, bouton, molette) qui ne nomme aucune fenêtre est pris (`SdlWindow.isWindowlessMouseOfGrab` : la fenêtre est la seule de SDL), et après les
   événements du tour SDL reçoit de nouveau son focus souris par son mode relatif remis (éteint puis rallumé : à l'allumage SDL prend la fenêtre du focus clavier), au plus une fois par seconde ; ce qui attend dans la file de SDL
   est servi avant (le mode relatif remis jette les mouvements en attente). Étape de `sdl-x11-input-check.sh` : `tools/x11-leave.c` envoie le `LeaveNotify` (un événement synthétique, que SDL lit comme celui du serveur) ;
   avant le correctif plus rien n'arrive, après le mouvement, le clic et le mouvement suivant arrivent. `SdlWindowWindowlessMouseTest` (4). Traces (`be19a6c`, DEBUG) : prise et relâchement, focus clavier, focus souris
   de SDL qui part ou revient sous capture, événements d'une autre fenêtre (au premier et à chaque puissance de dix).
7. **Pour l'essai suivant** (même commande, journal DEBUG). La visée meurt encore ? Si le journal dit « SDL's mouse focus left the window while the pointer is grabbed » puis « SDL sends the mouse events of the grab without a
   window », c'est le chemin du fait 4 et le correctif doit la ramener aussitôt. Sans ces lignes et sans entrée comptée pendant que la souris bouge, c'est XWayland qui n'envoie plus rien (fait 5) : un cran de molette ne
   la ramènera pas, Échap deux fois oui. Une flèche apparue sur le jeu au moment de la perte désigne aussi le fait 4.
8. **Fait de passage : la latence des mouvements bruts.** SDL passe l'heure du serveur X (`rawev->time`, en millisecondes) comme horodatage en nanosecondes (`SDL_x11xinput2.c:140`) : sous capture, `InputLatency` mesure pour
   ces mouvements le temps écoulé depuis le démarrage de SDL (33 888 ms à 09:56:41, 34 s après l'ouverture ; 130 933 ms à 09:58:18). C'est la cause exacte des chiffres aberrants du fait 4 de S1.3 ; à écarter de la mesure plus tard.
   **Écarté le 2026-12-13** : `SdlWindow.handleInput` lit aussi l'horloge de SDL (`SDL_GetTicksNS`) à la lecture de chaque entrée, et
   `InputLatency.stamped(horodatage, lecture)` ne croit l'horodatage que s'il est au plus 5 ms en avance sur la lecture et au plus 1 s en
   retard ; sinon l'entrée est mesurée depuis sa lecture et comptée (`restamped()`), et la ligne `Input latency` le dit (« N inputs since the last report had a
   timestamp off SDL's clock and were timed from their reading »). Pour ces mouvements, la mesure perd l'attente
   dans la file de SDL (le serveur X ne donne pas d'heure de l'horloge de SDL) ; les autres entrées gardent la mesure entière (`InputLatencyTest`).
9. **La relance au plus une fois par seconde, et ce que cela coûte.** `MouseFocus` (pur, horloge injectée, `MouseFocusTest`) porte l'état du correctif du fait 6 : le focus souris perdu, l'intervalle d'une seconde entre deux relances, l'effacement au relâchement de la capture, à la fermeture
   de la fenêtre, à un `MOUSE_ENTER` et au retour du focus clavier (SDL a repris son focus seul : pas de mode relatif remis pour rien). **Si SDL reperd son focus souris moins d'une seconde après une relance, il laisse tomber les boutons (fait 4) jusqu'à la relance suivante**, due
   une seconde après la précédente ; les mouvements sans fenêtre, eux, sont pris pendant ce temps. Le seuil évite qu'un focus que SDL perd sans cesse fasse clignoter le pointeur (le mode relatif éteint puis rallumé le montre un instant) ; c'est la constante `MouseFocus.INTERVAL_NS`.
   Les événements servis avant la relance (ce qui attendait dans la file de SDL) le sont comme ceux de la boucle : leurs actions s'exécutent aussitôt, avant le compte des entrées livrées, et un réveil que cette lecture attrape ne laisse pas sans service les actions postées d'un autre fil.

### S1.6 : l'essai à la main de l'utilisatrice : faits

Fait le 2026-12-13, **passé** (verdict de l'utilisatrice, sur son écran, labwc).
1. **Le pilote vidéo.** SDL a pris le pilote **`x11`** sous labwc (la ligne `SDL window … on the video driver 'x11'` du journal) : la fenêtre passe par XWayland, pas par Wayland natif. Les risques du §5 propres à
   Wayland natif (`pointer-constraints` et `relative-pointer` du compositeur, position de la fenêtre non lue) n'ont donc pas été éprouvés sur son poste ; ils restent à regarder sur une session qui donnerait `wayland`.
2. **Le problème de souris n'était pas un défaut du jeu.** Il venait du `disable-while-typing` de libinput sur son pavé tactile (le pavé est coupé pendant la frappe) ; corrigé dans **sa configuration de labwc**, rien à
   changer dans gale ni dans dementia. Cela ferme l'essai du 2026-12-12 (section précédente), dont le symptôme n'était donc pas celui que gale corrigeait.
3. **Ce qui a été gardé.** Le correctif de cette section (`22cc258`, `MouseFocus` : les mouvements sans fenêtre pris sous capture, le mode relatif remis une fois par seconde au plus) **est gardé** : il couvre le chemin de SDL
   décrit au fait 4 (un focus souris perdu sous capture), prouvé sous Xvfb, et ne coûte rien ailleurs ; le jet du premier mouvement de la capture (S1.1, fait 3) aussi.
4. **Ce que ça ouvre.** La bascule (S1.7), puis S4.7 (`dementia/doc/PACKAGING_S4.md`).

### S1.7 : faits

Fait le 2026-12-13 (gale : `GaleApplication.setPreferredWindow`, `Gale.setPreferredWindow`, `Backends`, `BackendsTest` ; dementia : `LaunchWindow`, `--window=awt|sdl`, `smoke.sh`, `reference-images.sh`, `RUN.md`, `CLAUDE.md`).
1. **Le choix.** `Backends.select` : `-Dgale.window` d'abord ; sinon la fenêtre préférée si elle montre l'API du backend et que `unavailable(api)` ne dit rien ; sinon la fenêtre par défaut de l'API et **une** ligne `WARN`
   (`the preferred window 'sdl' cannot open (REASON); the window 'awt' (OPENGL) is used instead (ask for one with -Dgale.window=NAME to refuse any replacement)`), jointe à celle du repli des backends quand les deux arrivent. Un nom
   inconnu fait de même. Un backend nommé (`-Dgale.backend=gl`) prend la préférence comme le choix par défaut. Chaîne : `gl` + `sdl` → `gl` + `awt` ; après R6bis `vulkan` + `sdl` → `gl` + `sdl` → `gl` + `awt` (`RUNTIME.md`).
2. **Un écart avec le §2.10 : `Gale.setPreferredWindow` statique.** Le texte dit « `GaleApplication.setPreferredWindow` dans le `main` de dementia », mais ce `main` n'a aucune `GaleApplication` à qui la dire : `Ewol.run` fait
   son `EwolContext` lui-même, et `onCreate` vient quand la fenêtre est déjà ouverte. Ajout, sur le modèle de `Gale.setIcon` / `GaleApplication.setIcon` : la méthode statique (dans `WindowIdentity`, vidée à la fin de la
   course) ; celle de l'application, quand elle en a une, passe devant. Ewol n'est pas touché.
3. **Un écart de plus : le silence pour une API que la fenêtre ne montre pas.** La fenêtre préférée qui ne montre pas l'API du backend (SDL avec `-Dgale.backend=null`, ou avant S1.4 avec GL) n'est pas une panne de la
   machine : fenêtre par défaut de l'API, une ligne `DEBUG`, pas de `WARN` (un test sur le périphérique nul ne doit pas avertir).
4. **dementia.** `LaunchWindow` (comme `LaunchBackend`, répondu par `main` avant le moteur) : `--window=awt|sdl`, une valeur qui n'est ni l'une ni l'autre sort en **2** (`dementia: unknown window 'glfw' in --window=glfw (awt or sdl)`) ;
   `Gale.setPreferredWindow` avec `sdl` sans l'option, avec ce qu'elle dit sinon, **après** la branche `--lab=weapon` (la vitrine d'armes est une fenêtre du laboratoire d'ege, pas le jeu : elle garde la fenêtre par défaut de gale).
   Une ligne d'`OptionHelp` ; `OptionHelpTest` l'a rangée parmi les options de `main`. `LaunchWindowTest` (4).
5. **Les outils.** `smoke.sh` : `SMOKE_WINDOW` vaut `sdl` par défaut (avant : `awt`, sauf sous `--backend=vulkan`), `awt` **épingle** `-Dgale.window=awt`, et une troisième valeur, **`game`**, n'épingle rien (l'environnement de SDL et
   `-Dgale.gl.samples` sont posés, pas `java.awt.headless`) : le jeu choisit seul, c'est elle qui prouve la bascule et `--window=awt` du jeu. `reference-images.sh` : `REF_WINDOW=awt` (le défaut) épingle `-Dgale.window=awt`, sans quoi les
   références d'AWT seraient jouées sous SDL ; `scene-bench.sh`, `smoke-vulkan.sh` et la voie Vulkan de `reference-images.sh` épinglent déjà `headless`, `smoke-inputs.sh` et `dist-smoke.sh` passent `SMOKE_WINDOW` en clair : rien à changer.
6. **Le lanceur de paquet (S4).** Rien à ajouter : il ne choisit ni la fenêtre ni le backend, passe `-Dgale.sdl.library=NOTRE:libSDL3.so.0` (la sonde de gale charge la même SDL3 que la fenêtre), ne passe pas
   `-Djava.awt.headless`, et laisse l'environnement tel quel ; `--window=awt` dans les options de lancement de Steam suffit pour revenir à AWT. Pas de paquet reconstruit ici (`dist-smoke.sh` demande Docker et `--online`).
7. **Éditeurs** (eMapFactory, eMapFactoryZeroK) : compilés contre ce gale (`mvn -o compile`, verts) ; ils ne demandent rien : AWT + GL, ce que `BackendsTest` prouve sans préférence (AWT pour GL) et le journal
   d'eMapFactory sous un Xvfb à soi, GL sur llvmpipe, 25 s : `Render backend 'gl' (OPENGL) in the window 'awt'`.
8. **Preuves.** gale : suite complète 895 tests, 0 échec (1 ignoré), dont `BackendsTest` 33 (6 nouveaux : préférence honorée, préférence indisponible avec un seul `WARN`, un `WARN` joint à celui des backends, `-Dgale.window`
   qui l'emporte dans les deux sens, une API que la fenêtre ne montre pas, un nom inconnu) et `GaleApplicationBeforeRunTest` (1 nouveau). dementia : suite complète 3 629 tests, 0 échec (3 625 avant, 4 nouveaux : `LaunchWindowTest`). `smoke.sh` sans option : `Render backend 'gl' (OPENGL) in the window 'sdl'`
   et `SDL window 800x600 pixels on the video driver 'x11'` ; `--window=awt` : `in the window 'awt'` ; `SMOKE_WINDOW=game` : `sdl`, et avec `--window=awt` dans les arguments du jeu : `awt` ; `SMOKE_WINDOW=game
   SMOKE_GALE_OPTS=-Dgale.sdl.library=/nonexistent/libSDL3.so.0` (SDL3 introuvable) : **une** ligne `WARN` (`the preferred window 'sdl' cannot open (SDL3 cannot be loaded (/nonexistent/libSDL3.so.0: ...)); the window 'awt' (OPENGL) is used instead`),
   le jeu joue sous AWT. `smoke-inputs.sh both` : 31 contrôles, `PASS` (même état sous AWT et SDL). Images : `REF_FUZZ=0 REF_MAX_PIXELS=0 reference-images.sh compare` **9 scènes à 0 px, 0 niveau** (AWT épinglé), **9 à 0 px** avec
   `REF_WINDOW=sdl`, et `compare --backend vulkan` sur lavapipe : 45 contrôles `PASS`, 0 `FAIL`, dans les bornes exactes du script, jamais une référence réenregistrée.
9. **Ce que ça ouvre.** `S4.7` (présentation du Deck : plein écran sans bordure de la fenêtre SDL, `display.json` `HANDHELD`, pause à la perte du focus) n'attend plus rien. R6.10 sous `vulkan` + `sdl` attend R6bis, qui dit quel backend
   gale prend par défaut ; `--backend=vulkan` joue déjà dans la fenêtre SDL. Reste à l'utilisatrice : rien pour S1.

### S1.7 : faits de la revue

Fait le 2026-12-13 (gale : `Backends`, `WindowContext`, `WindowIdentity`, tests ; dementia : `LaunchWindow`, `OptionHelp`, `CrashReport`, outils, docs). Les six constats de la revue de S1.7 :
1. **`--window` n'était qu'une préférence.** `--window=awt|sdl` **épingle** maintenant la fenêtre : `LaunchWindow.apply` pose `-Dgale.window=NAME` (comme `LaunchBackend` pose `-Dgale.backend` : la ligne de commande est le dernier mot
   sur un `-D`) ; seul le défaut, sans `--window`, appelle `Gale.setPreferredWindow("sdl")`. `-Dgale.window` seul et l'option se comportent pareil : ouvrir la fenêtre ou échouer avec la raison, jamais la remplacer (`--window=sdl`
   sans SDL3 échoue, la préférence aurait pris AWT). Une paire qui ne peut pas marcher, **AWT avec Vulkan**, est refusée par `main` avant tout démarrage (statut 2, message avec la sortie : `--window=awt` avec
   `--backend=vulkan`, mais aussi `-Dgale.window=awt` ou `-Dgale.backend=vulkan`, l'option l'emportant sur la propriété). `OptionHelp` le dit ; `LaunchWindowTest` (9 tests).
2. **Pas de repli après la sonde.** `Backends.Selection` porte un `fallback` (la fenêtre par défaut de l'API), seulement pour une fenêtre prise **pour la préférence** (jamais pour `-Dgale.window`, jamais quand la fenêtre est déjà
   la par défaut). `WindowContext.create` ouvre la fenêtre ; si `open` échoue (`SDL_CreateWindow`, pas de contexte GL 4.5 par EGL/GLX : la sonde ne fait que `SDL_Init`), elle est fermée, **une** ligne `WARN`
   (`the window 'sdl' failed to open (REASON): the window 'awt' (OPENGL) is used instead`) et la fenêtre par défaut s'ouvre ; si celle-ci échoue aussi, son erreur est lancée avec la première en `suppressed`.
   **Pourquoi c'est propre** : la fenêtre s'ouvre avant tout périphérique de rendu et toute ressource ; `SdlWindow.open` détruit déjà sa fenêtre et son contexte, quitte la vidéo (`SDL_QuitSubSystem`) et, pour la dernière
   fenêtre, SDL (`Sdl.windowClosed`) ; le chargeur GL (`GlContextLoader`, §7 « État global du chargeur ») n'est fait qu'à la création du périphérique, donc son état global n'a pas bougé ; le contexte raté rend le nom du fil
   et vide le contexte statique (`detachFromCaller`). **Où ce n'est pas faisable** : un échec **après** l'ouverture (le périphérique de la surface : `Driver.surfaceCreated`, `stop(1)`) : la boucle tourne déjà et le périphérique
   est un objet de cette fenêtre ; on ne rejoue pas. Le message nomme alors les autres fenêtres (`-Dgale.window=awt opens another window`, aussi pour une fenêtre épinglée qui échoue : ligne `ERROR`), et le rapport de
   plantage de dementia ajoute `Hint: the SDL3 window failed: start the game with --window=awt` (`CrashReport.windowHint`, `CrashReportTest`). Tests : `WindowContextFallbackTest` (fournisseur factice qui lève à l'ouverture,
   repli, fenêtre demandée jamais remplacée, repli qui échoue, 6 tests) et `BackendsTest` (le repli n'existe que pour la préférence). **Vrais essais** (`smoke.sh`, Xvfb à soi, llvmpipe, SDL3 chargée) :
   `SMOKE_WINDOW=game SMOKE_SDL_DRIVER=dummy` (nouvelle variable : la vidéo démarre, ses fenêtres n'ont pas d'OpenGL, donc la sonde passe et l'ouverture échoue) : `Render backend 'gl' (OPENGL) in the window 'sdl'`, **un** `WARN`
   de `WindowContext`, puis `in the window 'awt'`, le jeu joue (menu, partie, capture, statut 0) ; `SMOKE_SDL_DRIVER=bogus` (la sonde échoue : le chemin du premier repli, jamais joué avec SDL chargée dans un vrai JVM) :
   **un** `WARN` de `Backends`, AWT, statut 0 ; `--window=sdl` avec `-Dgale.sdl.library=/nonexistent/libSDL3.so.0` : pas de repli, `ERROR` puis le rapport avec le `Hint`.
3. **Précédence et appel tardif.** `WindowContext.create(app, args, selector)` (le sélecteur est `Backends::select`, factice dans les tests) : la préférence de l'application l'emporte sur `Gale.setPreferredWindow`, et la statique
   atteint le choix (test). Une préférence donnée après que `Gale.run` a choisi la fenêtre (`WindowIdentity.windowChosen`, remis à zéro par `clear`) donne une ligne `WARN` de `WindowIdentity` et n'a aucun effet.
4. **La raison de SDL dite deux fois.** Avec Vulkan au-dessus de `gl` (R6bis), SDL3 indisponible et préférée : le saut de Vulkan (`the window 'sdl' cannot open (R)`) puis l'avertissement de la préférence (`(R)` encore) : la
   deuxième mention devient `(for the reason given above)` (`BackendsTest`, la raison apparaît une fois).
5. **`k1smoke.sh`** tournait sous SDL par accident (`smoke.sh` vaut `sdl` par défaut depuis S1.7, avec `-Djava.awt.headless=true`) : il épingle `SMOKE_WINDOW=${SMOKE_WINDOW:-awt}`, l'état où ses vues ont été validées ; relancé une fois : `tools/k1smoke.sh 1 OUT`, statut 0, six vues, `in the window 'awt'`.
6. **Docs fausses avant.** `OptionHelp` (`--backend`) et `RUN.md` disaient « Vulkan quand la machine l'a » : alors `gl` (priorité 100) passait avant `vulkan` (50), Vulkan se demandait ; depuis R6bis (2026-12-13) gale essaie Vulkan d'abord puis `gl`.
**Preuves** : gale, suite complète **903 tests, 0 échec (1 ignoré)** (895 avant, 8 nouveaux : `WindowContextFallbackTest` 6, `BackendsTest` 2) ; dementia **3 635 tests, 0 échec** (3 629 avant : `LaunchWindowTest` 9 au lieu de 4, `CrashReportTest` 1
nouveau). `smoke.sh` : défaut (sdl), `--window=awt`, `--backend=vulkan`, `SMOKE_WINDOW=game`, `game` avec `--window=awt` dans les arguments du jeu : tous statut 0, la fenêtre attendue au journal. `--backend=vulkan --window=awt`,
`-Dgale.window=awt --backend=vulkan`, `-Dgale.backend=vulkan --window=AWT` : statut 2 et le message, sans fenêtre. `smoke-inputs.sh both` : 31 contrôles `ok`, `PASS`. `REF_FUZZ=0 REF_MAX_PIXELS=0 reference-images.sh compare` :
**9 scènes à 0 px, 0 niveau** ; `compare --backend vulkan` sur lavapipe : 45 `PASS`, 0 `FAIL` ; aucune référence réenregistrée.
