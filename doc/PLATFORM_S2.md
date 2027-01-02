# Lot S2 : les services de plateforme, avec une implémentation nulle

Date : 2026-12-09. Document de conception, à relire **avant tout code**. Il prépare S3 (Steamworks) et S4 (paquet, Steam Deck) de
`RENDER_BACKENDS.md` §7 : une API de services de plateforme (succès, overlay, utilisateur, langue, appareil…) derrière laquelle le jeu
tourne **sans Steam** par une implémentation nulle, comme le son avec `NullSoundSink`. Ce que les autres textes décident n'est pas
rediscuté : SDL3 pour la fenêtre du jeu (D7, `RENDER_BACKENDS.md` §4), FFM plutôt que JNI (D6, §6), le découpage de gale en modules
et la découverte par `ServiceLoader` (`RENDER_R5.md`), la saisie de texte par `keyboardShow` (`SDL_S1.md` §2.4), les règles du jeu
(`dementia/CLAUDE.md`, `dementia/doc/RULES_*.md`). Les chemins `Fichier.java:ligne` renvoient à `develop` au 2026-12-09 : gale
`e9d0ed2`, dementia `bab8d245`, ewol `88a49dd`.

**Les noms de Steamworks** cités ici sont écrits de mémoire, sans le SDK sous la main : **tous sont à vérifier dans le SDK** en S3.
Ceux dont le doute est réel portent la mention « à vérifier » à côté.

## 0. En bref

- **Où : dans gale** (Q-S2-1). L'API, l'implémentation nulle et le choix vont dans le module de base `gale` (paquet
  `org.atriasoft.gale.platform`, Java pur, aucune dépendance nouvelle) ; Steam ira dans un module **`gale-steam`** (S3), en FFM, pris
  en portée `runtime` par dementia seul, exactement comme `gale-vk`. Raison : ce qui doit tourner à chaque tour (la pompe des rappels,
  le rendu forcé quand l'overlay est ouvert) vit dans la boucle de gale, gale a déjà le patron du choix (`Backends`) et celui des
  liaisons FFM à la main (`Sdl`), et gale est déjà la couche « système » de la pile (fenêtres, presse-papiers, D-Bus, `openURL`). Le
  `dementia-steam` esquissé au §7 aurait demandé un artefact d'API à part (sinon cycle Maven) : c'est l'option (c) de Q-S2-1.
- **Une API neutre**, sans type de Steam : des identifiants en chaînes, un `Locale`, un `FormFactor`. Premier jet recommandé (Q-S2-2) :
  succès, overlay (état et écouteur), utilisateur (nom affichable, langue), appareil (bureau ou console portable). Statistiques et
  présence enrichie : S3 s'ils sont retenus.
- **Un seul fil natif, celui de la boucle.** Gale ouvre la plateforme avant la fenêtre (`Gale.run`), la **pompe à chaque tour**
  avant `onRegenerateDisplay`, et la ferme après `onDestroy`. Les écritures (débloquer un succès) viennent de n'importe quel fil et
  sont **mises en file**, appliquées à la pompe ; les lectures sont des instantanés ; les écouteurs sont appelés sur le fil de la boucle.
- **Échec : jamais d'exception pour le jeu.** Steam absent ou injoignable → implémentation nulle, **une ligne `WARN`** ; un appel qui
  échoue en route → une ligne `WARN`, puis nulle jusqu'à la fin (comme `GuardedSoundSink`). `-Dgale.platform=NOM` force un choix
  (et échoue fort, comme `-Dgale.backend`), le défaut prend la plus haute priorité disponible.
- **Overlay** : tant qu'il est ouvert, gale **dessine à chaque tour** (sans relayout) ; dementia **ouvre la pause** comme Échap, ce
  qui rend aussi le pointeur (le mode relatif de SDL) dont l'overlay a besoin. À la fermeture, la pause reste.
- **Succès** : un `AchievementTracker` de dementia écoute les `GameEvent` (comme le son et la télémétrie), ne touche jamais la
  simulation, et passe une porte d'éligibilité (pas sous `--capture`, `--debug-api`, `--observe`, ni au champ de tir ; mods : Q-S2-6).
- **Nuage** : recommandé par **Steam Auto-Cloud** (configuration Steamworks, aucun code) sur `settings.json`, `keys.json` et les futures
  sauvegardes (Q-S2-3).
- **Correction du §7** : par FFM, l'API plate ne peut pas enregistrer les objets de rappel C++ ; les rappels se lisent par le
  **dispatch manuel** (`SteamAPI_ManualDispatch_*`, à vérifier) dans la pompe, pas par `SteamAPI_RunCallbacks()`.
- **Sous-lots** S2.0 à S2.4 (§6), rien de natif, aucun changement de comportement sans Steam. **Questions** Q-S2-1 à Q-S2-6 (§8).

## 1. Inventaire

### 1.1 Ce que le jeu a aujourd'hui

| Sujet | Aujourd'hui | Où |
|---|---|---|
| Démarrage | `main` : options, journal, rapport de plantage, réglages (`SettingsFile`, sauf sous `--capture`), touches, sons en fond, `Gale.init`… `Ewol.run` ; `DementiaApp.onCreate` : touches lues, taille de fenêtre, vsync, thème, menu, crochet d'arrêt | `Dementia.java:43-105`, `DementiaApp.java:46-90` |
| Boucle | un tour de gale appelle `onRegenerateDisplay` de l'application tant qu'elle tourne (`GaleContext.java:602`), dessine ou non selon `isDrawingNeeded` ; SDL : un tour sans dessin attend au plus 10 ms (`SdlLoop.IDLE_SLICE_MS`) ; AWT : `runFrame` (`AwtWindow.java:739`) | gale |
| Simulation | pas fixes de 1/60 s (`GameWorld.FIXED_DT`, `GameWorld.java:148`), avancée par `GameLoop.periodicCall` (`GameLoop.java:498`, `advance` `:522`), lui-même appelé par `GameSceneWidget.onRegenerateDisplay` (`:399-402`) : **sur le fil de la boucle** | dementia |
| Événements | `GameEventBus` : envoi **synchrone** sur le fil de la simulation, un écouteur qui lève est journalisé (`GameEventBus.java`) ; 42 types (`GameEvent.java`) ; écouteurs : HUD, effets, son, télémétrie, `GameLoop.onGameEvent` (`GameLoop.java:205`, `:550`) | dementia |
| Fichiers du joueur | `~/.local/share/dementia/` (`UserData.java:25-27`, `XDG_DATA_HOME` ignoré) : `settings.json` (`SettingsFile.java:98`), `keys.json` (`KeyBindingsFile.java:80`), `maps/` (cartes du joueur, arène et champ de tir écrits, cartes générées, `MapDirectoryScanner.java:26`), fichiers de données du joueur (`weapons.json`…, `DataFiles.java:462`), `mods/` (`:486`, `:506`), `logs/` (`UserData.java:35`) ; écriture atomique `SafeFiles` | dementia |
| Sauvegardes de partie | **aucune** ; prévues par la campagne : `saves/<slot>/campaign.json`, 5 emplacements, règles de `PlayerJsonFile` (`doc/design/CAMPAIGN.md` §2.6) | — |
| Cache | pipelines Vulkan dans `$XDG_CACHE_HOME/atriasoft/gale/vulkan/` (`RENDER_VULKAN.md` V4), `Gale.setPipelineCacheDirectory` pour un dossier à soi : dementia ne l'appelle pas | gale |
| Nom du joueur | le combattant humain s'appelle `"Player"`, **dans le monde** (`GameScene.java:368`) | dementia |
| Langue | jeu en anglais seul, textes des menus non traduits (`MenuText.java:41`, `MainMenuEntry.java:8`) ; la langue du système ne sert qu'à deviner la disposition du clavier (`KeyboardLayoutDetector.java:129`) ; ewol sait traduire (`ETranslate`) | dementia, ewol |
| Pause | Échap → `togglePause` (`GameScene.java:152`, `:632`) → `showPauseMenu` (`:655` : monde en pause, pointeur rendu par `AimGrab.paused(true)`) ; `resume` (`:707`). **Aucune pause à la perte du focus** (`SDL_S1.md` §2.8) | dementia |
| Rendu à la demande | gale ne dessine que si l'application le demande ; la partie redessine à chaque tour, les menus et la pause à la demande | gale, ewol |
| Écran | fenêtre 1280 × 720 par défaut (`settings.json`), pas de plein écran dans les réglages ; `hudScale` ; ewol offre `Ewol.setUiScale` (`Ewol.java:82`), que dementia n'appelle pas | dementia, ewol |
| Saisie de texte | `TextField` / `TextArea` → `keyboardShow` (`GaleContext.java:497`) → `SDL_StartTextInput` ; le clavier à l'écran du Deck : « à vérifier en S4 » (`SDL_S1.md` §2.4) | gale |
| Manettes | **aucune** dans gale (`SDL_S1.md` §2.7) ; dementia : clavier et souris | — |
| Options de lancement | `GameOptions` / `OptionHelp` (`doc/RUN.md`, « Run ») ; lanceur `src/dist/bin/dementia:62` : `--enable-native-access=ALL-UNNAMED`, `DEMENTIA_JAVA_OPTS` | dementia |
| Captures d'écran | aucune touche dans le jeu ; `FrameCapture` de gale pour les images de référence (`--capture`) | gale, dementia |
| Parties hors joueur | `HeadlessMatch` (sans gale), `--capture`, `--debug-api` (l'`intent` pilote le joueur), `--observe`, le champ de tir, le laboratoire | dementia |

### 1.2 Les services, un par un

| Service | Besoin du jeu | Steamworks (à vérifier) | Dans S2 | Après |
|---|---|---|---|---|
| **Succès** | débloquer à un événement du jeu ; rien d'autre | `ISteamUserStats::SetAchievement`, `GetAchievement`, `StoreStats` ; les noms, textes et icônes sont saisis sur le site Steamworks, l'overlay les affiche | API + nulle + `AchievementTracker` + porte | S3 : Steam ; la liste : Q-S2-4 |
| **Statistiques** | seulement pour des succès à progression (« 100 victimes ») | `SetStat` / `GetStat` (entiers, flottants), `IndicateAchievementProgress` | non (Q-S2-2) | S3 si retenu |
| **Nuage** | retrouver réglages, touches et sauvegardes d'une machine à l'autre | **Auto-Cloud** (racine, sous-dossier et motifs saisis sur Steamworks, synchronisés par le client avant le lancement et après la sortie, aucun code ; racine Linux « home » à vérifier) ou `ISteamRemoteStorage::FileWrite` / `FileRead` | rien à coder si Auto-Cloud (Q-S2-3) | S3 : configuration Steamworks ; S4 : essai entre deux machines |
| **Présence enrichie** | « Dans le menu », « Escarmouche sur Valley »… | `ISteamFriends::SetRichPresence(clé, valeur)`, clé `steam_display` + jetons d'un fichier de localisation déposé sur Steamworks | non (Q-S2-2) | S3 si retenu |
| **Overlay** | savoir s'il est ouvert ; continuer à présenter des images ; mettre en pause | rappel `GameOverlayActivated_t` (`m_bActive`), `ISteamUtils::IsOverlayEnabled`, `ISteamFriends::ActivateGameOverlay*` | état, écouteur, rendu forcé, pause | S3 : rappel réel ; essai à la main |
| **Utilisateur** | un nom à afficher (tableau des scores, plus tard) | `ISteamFriends::GetPersonaName` | nom (vide sans plateforme) | affichage : lot de présentation, jamais dans le monde (§4) |
| **Langue** | la langue de l'interface, le jour où le jeu est traduit | `ISteamApps::GetCurrentGameLanguage` (noms d'API : `english`, `french`, `schinese`…, table à vérifier) | `Locale` (nulle : `Locale.getDefault()`) | traduction : un autre lot (ewol `ETranslate`) |
| **Steam Input** | jouer à la manette, au Deck | `ISteamInput` (ensembles d'actions, glyphes) ; sinon Steam présente au jeu une **manette virtuelle** que SDL3 voit comme une autre, ou traduit en clavier et souris (gabarits de bureau) | rien (§2.9) | manettes par SDL3 dans un lot d'entrée de gale |
| **Captures d'écran** | F12 de Steam | l'overlay les prend seul (crochet de l'échange GL, couche Vulkan) ; `ISteamScreenshots::HookScreenshots` / `WriteScreenshot` pour fournir les siennes | rien | S3 : vérifier que F12 marche sous SDL + GL et Vulkan |
| **Steam Deck** | plein écran, interface plus grande, clavier à l'écran dans les champs | `ISteamUtils::IsSteamRunningOnSteamDeck` (à vérifier), `IsSteamInBigPictureMode`, `ShowFloatingGamepadTextInput` (à vérifier) ; variable `SteamDeck=1` (à vérifier) | `FormFactor` (+ `-Dgale.platform.formFactor` pour l'essayer sur un bureau) | S3 : détection ; S4 : réglages par défaut, essai |
| **Options de lancement** | celles du jeu | Steam passe les « options de lancement » de l'utilisateur dans `argv` (`%command% --map=…`) ; `ISteamApps::GetLaunchCommandLine` pour `steam://run` (à vérifier) ; `SteamAPI_RestartAppIfNecessary(appId)` relance par Steam un jeu démarré hors de Steam | rien (le lanceur de S4 transmet `argv`) | S3 : décider de `RestartAppIfNecessary` |

### 1.3 Steamworks par FFM : ce que S3 rencontrera (et qui pèse sur l'API)

- **API plate** (`steam_api_flat.h`) : des fonctions C `SteamAPI_<Interface>_<Méthode>(self, …)` et des accesseurs versionnés
  (`SteamAPI_SteamUserStats_v0NN()`, suffixes à vérifier) ; le SDK livre aussi une description JSON de l'API (`steam_api.json`, à
  vérifier) dont un générateur pourrait tirer les liaisons, comme `tools/vk-bindings.sh` tire celles de Vulkan de `vk.xml`.
- **Rappels** : sans C++, pas de `CCallback` ; le **dispatch manuel** (`SteamAPI_ManualDispatch_Init`, `_RunFrame(pipe)`,
  `_GetNextCallback(pipe, &msg)`, `_FreeLastCallback(pipe)`, `SteamAPI_GetHSteamPipe`, à vérifier) lit une `CallbackMsg_t` (identifiant
  de rappel, pointeur, taille) par rappel. C'est la pompe de §2.3, sur le fil de la boucle. Il exclut `SteamAPI_RunCallbacks` (à vérifier).
- **Alignement** : les structures de rappel sont empaquetées à 4 octets sous Linux et macOS, 8 sous Windows
  (`VALVE_CALLBACK_PACK_SMALL` / `LARGE`, à vérifier) : un `uint64` peut être à un décalage non aligné ; les dispositions FFM le suivent,
  vérifiées contre `cc` sur les en-têtes (comme `tools/sdl-input-check.sh` le fait pour SDL).
- **Initialisation** : `SteamAPI_InitFlat(SteamErrMsg *)` dans les SDK récents, `SteamAPI_Init()` avant (à vérifier) ; échec = Steam
  absent, pas d'AppID, compte sans le jeu. **Avant** la fenêtre et le périphérique de rendu (recommandation de Valve pour l'overlay).
- **Bibliothèque** : `libsteam_api.so` (Linux 64 bits), `steam_api64.dll`, `libsteam_api.dylib` ; redistribuable **avec le jeu**,
  jamais dans un dépôt public (accord d'accès au SDK Steamworks, clauses exactes à vérifier) : ni en-têtes, ni binaire, ni
  `steam_api.json` dans un dépôt d'atria-soft.
- **Peu de fonctions** : une trentaine pour le premier jet (init, arrêt, dispatch, utilisateur, langue, succès, overlay, Deck) : à la
  main comme `Sdl` (`Sdl.java:266` pour le chargement, `:388` pour la liaison) suffit ; le générateur ne paie qu'au-delà.

### 1.4 Constats en passant (hors S2, signalés)

1. `UserData.directory()` ignore `XDG_DATA_HOME` (`UserData.java:25-27`). Pour Auto-Cloud c'est une **qualité** (un chemin fixe
   sous la racine « home ») : le jour où le jeu suivrait `XDG_DATA_HOME`, la configuration Auto-Cloud devrait suivre aussi.
2. Pas de pause à la perte du focus de la fenêtre : un joueur qui fait Alt+Tab en partie laisse les robots jouer. Un petit lot de
   dementia, indépendant de S2 (le même chemin que l'overlay, §2.8). **Fait en S4.7 (2026-12-13)** : gale dit le focus
   (`WindowListener.focusChanged`, `GaleContext.onFocusChange`, SDL et AWT), dementia le lit (`FocusPause`, `dementia/doc/RULES_PLATFORM.md`).
3. dementia ne nomme pas son application pour le gestionnaire de fenêtres (`Gale.setApplicationName`) : sous Steam, le regroupement
   des fenêtres et l'icône de gamescope suivent la classe X11. Pour S4.

## 2. Conception cible

### 2.1 Où le code va

| Lieu | Contenu | Lot |
|---|---|---|
| `gale` (base), paquet `org.atriasoft.gale.platform` | l'API, l'implémentation nulle, le choix, la garde, l'implémentation d'enregistrement pour les tests ; `META-INF/services/org.atriasoft.gale.platform.PlatformProvider` (la nulle) | S2.0 |
| `gale` (base), `Gale`, `GaleContext`, `WindowContext` | ouverture, pompe, rendu forcé, fermeture | S2.1 |
| `gale-steam` (nouveau module de gale) | `SteamPlatformProvider`, liaisons FFM, outil de vérification contre le SDK | S3 |
| dementia, paquet `org.atriasoft.dementia.platform` | `OverlayPause`, `Achievement`, `AchievementGate`, `AchievementTracker` | S2.2, S2.3 |

**Pourquoi gale** (Q-S2-1, recommandation (a)) :
- la pompe et le rendu forcé sont dans la boucle de gale (`GaleContext.drawWithContext`, `GaleContext.java:579`) : posés là, ils
  valent pour toute application et ne demandent rien à ewol ni à dementia ;
- le choix par `ServiceLoader`, la priorité, la sonde `unavailable()`, le refus d'un nom demandé et le message du module manquant
  existent déjà pour les rendus (`Backends.java:54-56`, `:72`) : même règle, même journal ;
- les liaisons FFM à la main, chargées au premier appel et jamais par les tests purs, existent (`Sdl`) ; les scripts de vérification
  sous `lourd -c` aussi (`tools/classpath.sh`) ;
- la base de gale ne gagne que des interfaces et une classe nulle, sans dépendance : les bibliothèques et les éditeurs ne voient rien
  changer ; seul dementia prendra `gale-steam` en `runtime`.

Les autres options : (b) un **nouveau dépôt** (`ePlatform`, artefacts `eplatform` puis `eplatform-steam`) : plus propre en apparence
(« gale » veut dire couche graphique), mais un dépôt de plus au manifeste, et la pompe et le rendu forcé devraient alors passer par un
crochet de gale à créer quand même ; (c) **dans dementia**, comme le §7 l'esquissait (`dementia-steam`) : l'API dans le jar de dementia
et `dementia-steam` qui en dépend ne peuvent pas être dans le même réacteur que le jeu qui le prend (cycle) ; il faudrait un artefact
d'API à part ou ajouter le jar Steam au seul paquet de S4, et la pompe se ferait par `Ewol.every(Duration.ZERO, …)` (`Ewol.java:124`).

### 2.2 L'API

Paquet `org.atriasoft.gale.platform`, Java pur. Aucune méthode ne lève, aucune ne bloque (sauf la fermeture, que gale seul appelle).

| Type | Rôle |
|---|---|
| `Platform` | les services d'une plateforme ouverte, une par processus |
| `PlatformProvider` | le fournisseur (`ServiceLoader`) : `name()`, `priority()`, `unavailable()` (sonde bon marché, `null` = rien contre), `open()` → `Platform` (lève avec la raison) |
| `Platforms` | le choix (§2.6) et la plateforme courante ; l'équivalent de `Backends` |
| `NullPlatform`, `NullPlatformProvider` | la nulle, priorité 0, toujours présente (§2.7) |
| `GuardedPlatform` | enveloppe celle qui est ouverte : file des écritures, écouteurs, repli sur la nulle à la première défaillance (§2.5) |
| `RecordingPlatform` | pour les tests (gale et dementia) : garde les appels, laisse le test poser l'utilisateur, la langue, l'appareil, ouvrir et fermer l'overlay ; aucun fournisseur ne la déclare |
| `FormFactor` | `DESKTOP`, `HANDHELD` (Steam Deck et semblables) |
| `PlatformUser` | enregistrement : `displayName()` (vide sans plateforme), `language()` (`Locale`) |

`Platform`, premier jet (Q-S2-2 (a)) :

| Méthode | Sens | Fil |
|---|---|---|
| `name()` | `null`, `steam`, `record`… pour le journal | tout fil |
| `user()` | instantané pris à l'ouverture | tout fil |
| `formFactor()` | instantané pris à l'ouverture ; `-Dgale.platform.formFactor=desktop\|handheld` le force quelle que soit la plateforme | tout fil |
| `unlockAchievement(String id)` | idempotent ; mis en file, appliqué à la pompe ; un identifiant inconnu de la plateforme : un `WARN` par identifiant | tout fil |
| `isAchievementUnlocked(String id)` | instantané rafraîchi à la pompe ; `false` tant que la plateforme ne sait pas | tout fil |
| `overlayActive()` | instantané rafraîchi à la pompe | tout fil |
| `onOverlay(Consumer<Boolean>)` → `AutoCloseable` | écouteur, appelé **sur le fil de la boucle** à chaque changement ; fermer le rend | tout fil (l'abonnement) |

Réservé à gale (paquet, pas public pour les applications) : `pump()`, `close()`. Accès de l'application : `Gale.platform()` (statique,
jamais `null`) et `GaleContext.getPlatform()`.

Si Q-S2-2 prend (b) : `addStat(String, int)`, `stat(String)`, `achievementProgress(String, int, int)`, `setPresence(String, String)`,
`clearPresence()`, mêmes règles (écritures en file). Si Q-S2-3 prend (b) : un `CloudFiles` (`read`, `write`, `list`) dont
l'implémentation nulle est le dossier du joueur. Aucun type de Steam dans l'API, aucune option de Steam dans ses signatures : l'AppID
et le chemin de la bibliothèque seront des options de `gale-steam` (§2.10).

### 2.3 Fils d'exécution

- **Un seul fil appelle la bibliothèque de la plateforme : celui de la boucle** (SDL : le fil de `Gale.run` ; AWT : l'EDT), celui qui
  dessine et sert la file GUI (`SDL_S1.md` §2.5). La pompe, l'application des écritures, la lecture des rappels et la fermeture
  (`operatingSystemShutdown`, sur le fil GUI) y tournent.
- **La pompe** : dans `drawWithContext`, sous le verrou des événements, **juste avant** `this.application.onRegenerateDisplay(this)`
  (`GaleContext.java:602`), seulement quand l'application tourne. Elle applique la file des écritures, lit les rappels (S3 : le dispatch
  manuel), rafraîchit les instantanés, puis appelle les écouteurs. Fréquence : chaque tour, donc 60 fois par seconde quand le jeu dessine
  et au moins 100 fois quand il attend (SDL, `SdlLoop.IDLE_SLICE_MS`) ; AWT : chaque `runFrame`.
- **Écritures** (`unlockAchievement`, plus tard statistiques et présence) : de n'importe quel fil, dans une file concurrente, appliquées
  dans l'ordre à la pompe suivante. Les événements du jeu arrivent déjà sur le fil de la boucle (`GameEventBus` synchrone dans
  `world.advance`) : un succès débloqué pendant le tick l'est à la pompe du tour suivant, un tour plus tard au plus.
- **Écouteurs** : appelés par la pompe, sur le fil de la boucle, **avant** `onRegenerateDisplay` : une pause ouverte par l'overlay se
  voit dans l'image de ce tour, et le monde ne fait pas un pas de plus. Un écouteur qui lève est journalisé, les autres sont appelés
  (comme `GameEventBus`).
- **Jamais** d'appel natif depuis `GaleAsync` (`onPeriod`), le son, le serveur de l'API de débogage, un crochet d'arrêt : ils écrivent
  dans la file ou lisent les instantanés.

### 2.4 Durée de vie

1. **Ouverture, une fois par processus** : par `Gale.run` seul, **avant** `WindowContext.create` (`Gale.java:85-93`, `WindowContext.java:69-70`), donc avant la fenêtre et le
   périphérique de rendu, comme Steam le veut pour son overlay. `Gale.platform()` n'ouvre rien : avant `Gale.run` c'est la nulle (une application qui veut la
   langue dans son `main` la lit dans la plateforme une fois `run` lancé). Un second `open()` garde celle qui est ouverte. Une ligne `INFO` : `Platform: null` ou `Platform: steam (form factor
   desktop, language fr)` ; **jamais le nom de l'utilisateur** ni son identifiant (§4).
2. **Pompe** à chaque tour tant que l'application tourne (§2.3).
3. **Fermeture** par gale dans `operatingSystemShutdown` (`GaleContext.java:959`), **après** `onDestroy` (`:997`) : la file est vidée
   (les succès débloqués pendant la dernière image partent), puis la fermeture propre à l'implémentation (S3 : `StoreStats`,
   `SteamAPI_Shutdown`). Aussi quand `Gale.run` lève (`GaleStartException`, aucune fenêtre).
4. **Après la fermeture** (et avant l'ouverture), `Gale.platform()` rend la nulle : le crochet d'arrêt de dementia (`DementiaApp.java:67`) ou un rapport de
   plantage ne touchent jamais un objet fermé.
5. **Sans `Gale.run`** (`HeadlessMatch`, tests, outils), rien n'est ouvert : les classes de dementia reçoivent la plateforme par leur
   constructeur, et ces chemins n'en donnent pas (pas de suivi des succès).

### 2.5 Échec et repli

- **À l'ouverture**, choix par défaut : un fournisseur dont `unavailable()` donne une raison, ou dont `open()` lève, est passé ; on
  prend le suivant, jusqu'à la nulle. Si l'on a passé autre chose que la nulle : **une** ligne `WARN` (`Platform: steam unavailable
  (Steam is not running), the game runs without it`), comme le repli des rendus (`RUNTIME.md`, « Choice and fallback »).
- **Nom demandé** (`-Dgale.platform=steam`) qui ne peut pas s'ouvrir : `GaleStartException` avec la raison ; un nom connu dont le
  module manque (`steam` → `org.atriasoft:gale-steam`) : le message nomme le module à ajouter en `runtime` (R5, `Backends.java:54`).
  C'est pour le développement et les essais : un joueur ne passe jamais `-Dgale.platform`.
- **En route** : `GuardedPlatform` attrape tout `Throwable` d'un appel (exception FFM, état interdit de l'implémentation), écrit
  **une** ligne `WARN` avec la raison, ferme l'implémentation au mieux et devient la nulle pour le reste du processus ; le jeu ne voit
  jamais d'exception (le modèle : `GuardedSoundSink`, `SoundSinks.java:42-58`). Les écouteurs reçoivent `false` (overlay fermé).
- **Hors de portée** : un plantage natif dans `libsteam_api` (signal) ; S3 le surveille par ses vérifications et le compte des
  `hs_err` de `smoke.sh`.

### 2.6 Choix et découverte

- `ServiceLoader.load(PlatformProvider.class, …)`, chaque module déclare le sien dans son `META-INF/services` (la base : la nulle ;
  `gale-steam` : Steam, priorité 50). Tri par priorité décroissante puis par nom, comme `Backends.renderBackends()` (`Backends.java:72`).
- Un fournisseur qui ne se charge pas (`ServiceConfigurationError` : classe absente, constructeur qui lève) est passé avec un `WARN` qui dit la
  raison, la recherche continue sans lui (`ServiceLoader.stream()`) ; sauf si `-Dgale.platform` le nomme (ou si l'entrée en défaut ne dit pas
  laquelle elle est) : échec dur, comme un nom demandé qui ne s'ouvre pas.
- **Propriété** `-Dgale.platform=NOM` (`null`, `steam`) : prioritaire, jamais remplacée (§2.5).
- **Défaut** : la plus haute priorité disponible ; avec le seul `gale` sur le chemin de classes, c'est la nulle, sans `WARN`.
- **Outils** : à partir de S3, `smoke.sh`, `reference-images.sh`, `scene-bench.sh` et les vérifications de gale passent
  `-Dgale.platform=null` explicitement (aucune notification de l'overlay dans une image, aucun succès débloqué par un outil).
- **Option** de S2 : `-Dgale.platform.formFactor` seule. S3 ajoutera les siennes (`gale.steam.library`, l'AppID) sans toucher l'API.

### 2.7 L'implémentation nulle

Comme `NullSoundSink` : n'ouvre rien, ne garde rien, ne lève jamais. `user()` : nom vide, `Locale.getDefault()` ; `formFactor()` :
`DESKTOP` (ou la propriété) ; `unlockAchievement` : une ligne `DEBUG` (`Achievement FIRST_BLOOD: no platform, not kept`) pour voir le
suivi des succès travailler pendant le développement ; `isAchievementUnlocked` : `false` ; overlay jamais ouvert. **`formFactor()`** : `DESKTOP`,
sauf `SteamDeck=1` dans l'environnement (Steam le pose pour tout jeu lancé sur le Deck, un « jeu non-Steam » compris : S4.7, `FormFactor.ofSteamDeck`),
et la propriété la force dans les deux cas. Pas de succès locaux
(un fichier dans le dossier du joueur) : seulement si Q-S2-5 le demande un jour, sous forme d'une implémentation `local`.

### 2.8 Overlay : rendu forcé, pause, pointeur

- **Rendu forcé** (gale, S2.1) : dans `drawWithContext`, après la pompe, `overlayActive()` vaut une demande de dessin pour ce tour
  (`needRedraw`), **sans** `forceRedrawAll` (`GaleContext.java:224`) : aucun widget n'est remis en page, la même image est seulement
  présentée à nouveau, et l'overlay (qui dessine à l'échange GL ou dans la couche Vulkan) a son image à chaque tour, au rythme du budget
  de la boucle. Ferme le point « forcer le rendu continu » du §7.
- **Pause** (dementia, S2.2) : `GameScene` s'abonne à `onOverlay` à sa création, rend l'abonnement avec ses ressources de partie.
  Ouverture de l'overlay, **partie en cours, pas déjà en pause, pas terminée** (`world.phase() != MATCH_OVER`) → le même chemin
  qu'Échap (`showPauseMenu`, `GameScene.java:655`). Rien dans les menus, le laboratoire, sous `--capture`.
- **À la fermeture de l'overlay, la pause reste** : le joueur reprend par Échap ou « Resume », comme après une pause qu'il a ouverte
  lui-même ; il ne se retrouve pas en plein combat la main loin du clavier. (Décision de conception, à revoir à l'essai de S3.)
- **Pointeur** : la pause rend la capture (`AimGrab.paused(true)` → mode relatif de SDL coupé), ce dont l'overlay a besoin pour son
  propre curseur (à vérifier en S3) ; le mouvement de fin de capture est déjà jeté par gale (`SDL_S1.md` §7, « La pause sous SDL »).
- **Fenêtre AWT** : l'overlay n'y est pas visé (§7 de `RENDER_BACKENDS.md`) ; la règle s'y applique pareil, elle ne coûte rien.

### 2.9 Steam Input, manettes, Steam Deck

- **Manettes : lot d'entrée G1 fait (2027-01-02)**, dans le module de base, paquet `org.atriasoft.gale.gamepad`. SDL3 voit les
  manettes que Steam Input présente (des manettes virtuelles) comme des manettes ordinaires ; un jeu sans manettes reste jouable au
  Deck par un gabarit de Steam Input qui traduit en clavier et souris (à vérifier à l'essai de S4). **Pas d'`ISteamInput`** ni en S2
  ni en S3 : il lierait les entrées à Steam, alors que SDL3 reçoit déjà la configuration de Steam Input. L'API de plateforme ne dit
  rien des entrées. Ce que G1 couvre :
  - la fenêtre SDL démarre le sous-système `SDL_INIT_GAMEPAD` avec elle (un échec : une ligne `INFO` par processus, pas de manette,
    la fenêtre s'ouvre comme avant), ouvre chaque manette à `SDL_EVENT_GAMEPAD_ADDED` (`SDL_OpenGamepad`), la ferme au retrait et
    toutes à la fermeture de la fenêtre ; `SdlGamepads` (pur, testé sans SDL) lit les événements ajout, retrait, bouton, axe ;
    `-Dgale.gamepad=false` saute le sous-système entièrement (une ligne `INFO`, aucun appel à SDL pour les manettes) ;
  - un axe dont la valeur égale la dernière envoyée pour cette manette est jeté par `SdlGamepads` avant d'être posté au fil de
    l'application : un stick bruité ne réveille pas la boucle pour rien ;
  - chaque manette branchée est un `Gamepad(id, slot, name)` : `id` à partir de 1, jamais réutilisé (une manette rebranchée en reçoit
    un neuf), `slot` le plus petit libre à partir de 0, repris par la manette suivante (joueur 1, 2…) ;
  - les événements arrivent à l'application sur son fil GUI, par la même file que le clavier : `GaleApplication.onGamepadAdded`,
    `onGamepadRemoved`, `onGamepadButton` (les 15 boutons standard de SDL, `GamepadButton`), `onGamepadAxis` (`GamepadAxis` :
    sticks dans [-1, 1], -1 en haut et à gauche comme SDL, gâchettes dans [0, 1]) ; une valeur inchangée n'est pas renvoyée ; au
    retrait, les boutons tenus sont relâchés et les axes ramenés à 0 avant `onGamepadRemoved` (la manette est retirée de la liste
    d'abord : une exception de l'application ne la laisse pas listée ; pendant ces relâchements, `getGamepadState(id)` rend
    donc null) ;
  - à la **perte du focus** de la fenêtre (SDL et `headless`), `GaleContext.operatingSystemFocus` relâche chaque bouton tenu et
    ramène à 0 chaque axe non nul de chaque manette, par les événements ordinaires et dans l'ordre du retrait (manettes par slot,
    boutons puis axes) ; les manettes restent branchées. Sans cela un bouton tenu pendant un Alt+Tab ne serait jamais relâché (SDL
    n'envoie rien à une fenêtre sans focus) et un jeu continuerait d'accélérer. Au retour du focus, SDL ne renvoie pas l'état
    courant : un bouton encore tenu n'est revu qu'à son prochain changement ;
  - l'état se lit aussi : `GaleContext.getGamepads()` (triées par slot), `getGamepadState(id)` (un instantané, lisible de tout fil) ;
  - aucune zone morte imposée : seulement `StickButtons.read(x, y, press, release, previous)`, qui lit un stick comme quatre
    directions avec un seuil et une hystérésis (pour les menus) ;
  - `StickButtons.read` exige 0 <= `release` < `press` <= 1 (des seuils égaux ne laissent pas d'hystérésis) ;
  - la fenêtre `headless` simule des manettes (`plugGamepad`, `unplugGamepad`, `simulateGamepadButton`, `simulateGamepadAxis`) et
    le focus (`simulateFocus`) par le même chemin que SDL, pour les tests.
  - Limites connues : SDL n'envoie les événements de manette que **quand la fenêtre a le focus** (réglage par défaut de
    `SDL_HINT_JOYSTICK_ALLOW_BACKGROUND_EVENTS`) ; le chemin SDL n'a pas encore été essayé avec une vraie manette (les décalages des
    structures sont vérifiés par `SdlConstantsCheck` sur les en-têtes) ; une **seconde fenêtre SDL dans le même processus** ne voit
    pas les manettes déjà branchées (SDL n'envoie `SDL_EVENT_GAMEPAD_ADDED` qu'une fois par manette, à la première initialisation du
    sous-système ; non corrigé, une application gale n'a qu'une fenêtre).
  - **Hors du lot** : vibrations (rumble, gâchettes), capteurs (gyroscope, accéléromètre), pavés tactiles, palettes et boutons
    `MISC`, remappage (`SDL_EVENT_GAMEPAD_REMAPPED`, table de correspondances), type de manette pour les glyphes, manettes non
    reconnues comme gamepad (joysticks bruts). Les liaisons de `GameAction` restent à faire dans chaque jeu.
- **Deck** : `formFactor()` ; dementia en tirera en S4 des **valeurs par défaut de présentation** seulement (plein écran sans bordure,
  `Ewol.setUiScale`, `hudScale` plus grand), jamais au-dessus d'un `settings.json` écrit par le joueur, jamais une règle de partie (§4).
- **Clavier à l'écran** : `keyboardShow` (`GaleContext.java:497`) reste l'unique entrée. Si `SDL_StartTextInput` n'ouvre pas le clavier de
  Steam au Deck (à vérifier en S4), S3 ajoutera `Platform.showTextInput(…)` (`ShowFloatingGamepadTextInput`, à vérifier), appelé par gale
  sur `keyboardShow` quand `formFactor()` est `HANDHELD`.

### 2.10 Ce que S3 trouvera prêt, et ce qu'il fixera

- Le module `gale-steam` : `SteamPlatformProvider` (priorité 50 ; `unavailable()` : bibliothèque introuvable, `SteamAPI_IsSteamRunning`
  faux, à vérifier), les liaisons (à la main ou générées, §1.3), le dispatch manuel dans `pump()`, la table des langues de Steam vers
  `Locale`.
- **Trouver `libsteam_api.so`** : `-Dgale.steam.library=CHEMIN` (le lanceur de S4 le pose : `$HERE/lib/libsteam_api.so`), sinon
  `SymbolLookup.libraryLookup("libsteam_api.so", Arena.global())` (recherche de `dlopen` : `LD_LIBRARY_PATH`, le runtime de Steam) ;
  jamais `System.loadLibrary`. En développement, `STEAMWORKS_SDK` (variable du poste, jamais commise) donne le chemin du redistribuable
  à `play.sh --platform=steam`.
- **`steam_appid.txt`** : en développement seulement, dans le dossier de travail du jeu lancé hors de Steam (à vérifier : dossier
  courant ou celui de l'exécutable, la variable `SteamAppId` en remplacement), écrit par `play.sh --platform=steam` sous `target/`,
  **ignoré par git**, **jamais dans le dépôt Steam**. AppID 480 (*Spacewar*, l'application d'essai de Valve, qui a des succès) tant
  que Dementia n'a pas le sien (à vérifier).
- **Lancement** : `--enable-native-access=ALL-UNNAMED` est déjà dans le lanceur (`src/dist/bin/dementia:62`) ; il doit garder
  `LD_PRELOAD` (l'overlay GL) et les variables de la couche Vulkan de Steam (S4) ; gale ne coupe les couches implicites que dans ses
  scripts de vérification, à confirmer pour la couche de l'overlay en S3.
- **À décider en S3** : `SteamAPI_RestartAppIfNecessary` ; les succès réels (Q-S2-4) ; le rappel de `UserStatsReceived_t` avant les
  lectures.

### 2.11 Ce qu'on ne fait pas dans S2

Aucun code Steam, aucune bibliothèque native, rien du SDK ; pas de statistiques ni de présence (sauf Q-S2-2 (b)) ; pas d'API de nuage
(sauf Q-S2-3 (b)) ; pas de manettes, pas de clavier à l'écran ; pas d'écran de succès dans le jeu ; pas de DRM ; pas de traduction ; le
nom de la plateforme n'est affiché nulle part.

## 3. Points d'intégration dans le jeu

| Point | Où | Ce que S2 y fait |
|---|---|---|
| Démarrage | `Dementia.java:81-104` (avant `Ewol.run`) ; `Gale.run` (`Gale.java:85`) | rien dans dementia : gale ouvre la plateforme avant la fenêtre. La ligne `INFO` de gale suffit au journal |
| Pompe | `GaleContext.java:602` (gale) | rien dans dementia ; gale pompe et force le dessin (§2.3, §2.8) |
| Pause sur l'overlay | `GameScene.java:152` (Échap), `:632` (`togglePause`), `:655` (`showPauseMenu`), `:707` (`resume`) | `GameScene` s'abonne à `onOverlay` ; `OverlayPause` (pur : partie en cours, pas en pause, pas terminée) décide ; l'abonnement est rendu avec la scène |
| Chemins de sauvegarde | `UserData.java:25-37`, `SettingsFile.java:98`, `KeyBindingsFile.java:80`, `DataFiles.java:462`, `:486`, `:506`, `MapDirectoryScanner.java:26` ; `saves/` à venir (`CAMPAIGN.md` §2.6) | rien à coder si Auto-Cloud ; la liste des fichiers synchronisés est écrite dans `doc/RUN.md` (S2.4) |
| Assemblage d'une partie | `GameScene.java:385-392` (télémétrie, boucle et son, ajoutés à `MatchResources`) | l'`AchievementTracker` est créé là, abonné au bus du monde, ajouté à `MatchResources` (fermé avec la partie, `MatchResources.java:19`) |
| Succès | `GameEventBus` (synchrone), événements `CombatantKilled` (`killerId`, `headshot`, `teamKill`, `cause`), `MatchOver` (`winnerTeam`, `winnerId`), `PlaceCompleted`, `SecretFound` (`found`, `total`) | le suivi lit ces événements et l'identifiant du joueur ; il n'écrit rien dans le monde |
| Nom du joueur | `GameScene.java:368` (`"Player"` dans le monde) | rien : le nom de la plateforme ne va jamais dans le monde (§4) |
| Steam Deck | `DementiaApp.java:52-56` (taille, vsync) | rien en S2 ; S4 y lira `formFactor()` |

**Succès d'exemple** pour le squelette de S2.3 (la liste réelle : Q-S2-4 ; « le joueur » = le combattant humain de la partie) :

| Identifiant | Condition | Événement |
|---|---|---|
| `FIRST_BLOOD` | le joueur tue un ennemi | `CombatantKilled`, `killerId` = joueur, `teamKill` faux |
| `HEADSHOT` | le joueur tue d'un tir à la tête | idem, `headshot` vrai |
| `MATCH_WON` | le joueur gagne une partie | `MatchOver`, `winnerId` = joueur, ou `winnerTeam` = son équipe |
| `PLACE_COMPLETED` | le joueur finit un lieu de la campagne | `PlaceCompleted` |
| `ALL_SECRETS` | tous les secrets d'un lieu | `SecretFound`, `found == total` |

## 4. Déterminisme et équité

Les règles de dementia tiennent sans exception : la simulation ne dépend ni du rendu ni du son, elle est déterministe (même graine,
mêmes contrôleurs, même partie, `DeterminismGuardTest`), les contrôleurs n'écrivent que `ControlIntent` (`RULES_BOTS.md`).

1. **La plateforme est une présentation, comme le son** (`RULES_AUDIO.md`, « Sound is a presentation »). Aucune source de `game/`,
   `world/`, `ai/`, `physics/` ne nomme `org.atriasoft.gale.platform` ni `org.atriasoft.dementia.platform` : `PlatformIsolationTest`, sur
   le modèle d'`AudioIsolationTest` (`AudioIsolationTest.java:28`).
2. **Rien de la plateforme n'entre dans une partie** : ni graine, ni nom (le combattant reste `"Player"`, `GameScene.java:368` ; un nom
   affiché sera substitué par le HUD et le tableau des scores, côté présentation), ni langue, ni appareil dans `MatchConfig`, `GameRules`,
   le niveau des robots ou la visée. Le Deck ne change que des valeurs par défaut de `DisplaySettings` et l'échelle de l'interface.
3. **Le suivi des succès lit, n'écrit jamais** : abonné au bus à la construction de la partie (après les robots, la télémétrie et le son, avant l'écouteur de la scène de la fenêtre), il ne publie rien, ne garde que des
   compteurs à lui, fait un travail constant par événement, n'appelle la plateforme que par la file. Les ticks et le temps qu'il lit sont
   ceux de l'événement, jamais l'horloge. `PlatformDeterminismTest` : la même partie à graine fixe, robots seuls et un joueur
   scripté, avec et sans suivi branché sur une `RecordingPlatform`, donne les mêmes événements et le même état final (comme
   `ObserverDeterminismTest`).
4. **La pause de l'overlay est la pause du joueur** : en partie seul contre des robots, elle gèle tout le monde à la fois, robots
   compris ; ce n'est pas une entrée nouvelle (Échap l'est déjà). Le jour du multijoueur en lockstep (cité par `DeterminismGuardTest`),
   une pause locale ne gèlera plus les autres : l'overlay ne mettra plus en pause, à reprendre alors.
5. **Un succès ne débloque rien dans le jeu** : aucune arme, aucun aspect, aucun bonus ne dépend d'un succès ou d'une statistique de la
   plateforme, et rien n'est relu de la plateforme pour la partie.
6. **Porte d'éligibilité** (`AchievementGate`, pure) : pas de succès sous `--capture`, `--debug-api` (l'`intent` pilote le joueur,
   `DebugCommands.java:184-200`), `--observe` (pas de joueur), au champ de tir, ni dans `HeadlessMatch` (pas de plateforme) ; mods et
   fichiers de données du joueur : Q-S2-6 ; et, après la revue (§9, « S2 : corrections »), une carte que le jeu n'a pas faite et `--loadout`.
7. **Vie privée** : le nom affiché et l'identifiant Steam ne vont jamais au journal, dans un rapport de plantage (`CrashReport`), dans la
   télémétrie ni dans l'API de débogage.

## 5. Vérifications

Règles : **aucune bibliothèque de plateforme dans `mvn test`** (comme V9 pour Vulkan et SDL3) ; jamais Steam sur une machine
d'intégration ; l'essai avec Steam (S3) est celui de l'utilisatrice, sur son poste et son compte. Essais ciblés sous `lourd -c`, suites
complètes une fois à la fin de chaque dépôt.

1. **gale, tests purs** (base) : `PlatformsTest` (des fournisseurs factices, comme `BackendsTest` : défaut nul sans `WARN`, priorité,
   repli annoncé une fois, nom demandé qui ne s'ouvre pas → `GaleStartException`, nom connu sans module → le message du module) ;
   `GuardedPlatformTest` (un appel qui lève : un `WARN`, puis la nulle, les écouteurs reçoivent `false`, plus rien n'atteint
   l'implémentation ; une écriture d'un autre fil appliquée à la pompe, dans l'ordre ; la file vidée à la fermeture) ; `NullPlatformTest`
   (rien ne lève, `formFactor` par la propriété) ; `RecordingPlatformTest`.
2. **gale, avec un périphérique nul** (`gale-null`, `HeadlessWindow` + `-Dgale.backend=null`) : `PlatformLoopTest` : la pompe tourne une
   fois par tour, avant `onRegenerateDisplay` ; overlay ouvert → une image dessinée à chaque tour sans rien à redessiner, fermé → plus
   d'image ; l'écouteur appelé sur le fil de la boucle ; fermeture après `onDestroy`, file vidée ; `Gale.platform()` après la fin rend la
   nulle. `BackendsTest`, `GaleRunTest`, les tests de frontière de R5 : inchangés.
3. **dementia, tests** : `OverlayPauseTest` (partie en cours → pause ; déjà en pause, partie terminée, menu, laboratoire, capture → rien ;
   overlay fermé → la pause reste) ; `AchievementTrackerTest` (sur des suites d'événements : victime du joueur contre victime d'un robot,
   coup de son équipe, tir à la tête, victoire seul et en équipe, match nul, lieu fini, tous les secrets ; un succès une fois) ;
   `AchievementGateTest` ; `PlatformIsolationTest` ; `PlatformDeterminismTest`. Inchangés : `AudioIsolationTest`,
   `DeterminismGuardTest`, `ObserverDeterminismTest`, `ModeIndependenceTest`.
4. **Le jeu, inchangé sans Steam** : `smoke.sh` (menu, arène, champ de tir) avec la ligne `Platform: null` au journal et rien d'autre ;
   `reference-images.sh compare` : 9 scènes à 0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`) ; `smoke-inputs.sh` inchangé.
5. **S3, plus tard** : `tools/steam-check.sh` (dispositions et constantes contre les en-têtes du SDK par `cc`, comme `sdl-input-check.sh`)
   lancé seulement avec `STEAMWORKS_SDK` ; l'essai réel (overlay, F12, un succès de Spacewar) à la main par l'utilisatrice.

## 6. Sous-lots

Chaque sous-lot garde tous les builds verts, fait un ou deux commits par dépôt, et écrit ses faits au §9 (un commit de doc). Ordre :
S2.0 → S2.1 → S2.2 et S2.3 (en parallèle, deux fichiers différents de dementia) → S2.4. dementia compile contre le `gale` installé :
`mvn install -DskipTests` de gale après S2.1, avant S2.2.

| Lot | Dépôts, commits | Contenu | Prouvé par |
|---|---|---|---|
| **S2.0** API | gale 1–2 | paquet `platform` (§2.2), `META-INF/services` de la nulle, `GuardedPlatform` (file, repli), `RecordingPlatform` | tests purs du §5.1 ; tests de frontière de R5 verts (aucune dépendance nouvelle) |
| **S2.1** boucle | gale 1, doc 1 | `Gale.platform()`, ouverture dans `Gale.run` avant la fenêtre, pompe et rendu forcé dans `drawWithContext`, fermeture dans `operatingSystemShutdown` ; `RUNTIME.md` (`-Dgale.platform`, `-Dgale.platform.formFactor`, le repli), `API.md`, `CLAUDE.md` | `PlatformLoopTest` ; `render-api-check.sh` et `sdl-input-check.sh` inchangés ; suite complète de gale une fois |
| **S2.2** overlay | dementia 1 | `platform/OverlayPause`, abonnement de `GameScene` rendu avec la scène ; `ARCHITECTURE.md` (le paquet) | `OverlayPauseTest` ; `smoke.sh` menu et arène ; 9 scènes à 0 px |
| **S2.3** succès | dementia 1–2 | `Achievement` (Q-S2-4), `AchievementGate` (Q-S2-6, avec ce qu'il faut à `DataFiles` pour savoir si un mod ou un fichier du joueur est actif), `AchievementTracker` dans l'assemblage de `GameScene` ; `doc/RULES_PLATFORM.md` (« la plateforme est une présentation ») et sa ligne dans `CLAUDE.md` | tests du §5.3 ; suite complète de dementia une fois |
| **S2.4** nuage et clôture | dementia doc 1, gale doc 1 | la liste Auto-Cloud (Q-S2-3) dans `doc/RUN.md` et `PLAYER_README.md` ; faits au §9 ; S3 peut commencer | relecture |

## 7. Risques

- **L'overlay et la fenêtre AWT** : l'overlay vise la fenêtre SDL ; S3 suppose la bascule du jeu en SDL (S1.7) faite.
- **Dispatch manuel** au lieu de `SteamAPI_RunCallbacks`, **alignement à 4** des structures sous Linux : deux points à prouver contre le
  SDK au début de S3 ; une erreur de décalage lit des valeurs fausses sans planter. D'où l'outil de vérification par `cc`.
- **Licence** : un fichier du SDK commis dans un dépôt public. `.gitignore` de `steam_appid.txt` et `libsteam_api.*` dès S3 ; aucun
  chemin du SDK dans un script commis, seulement `STEAMWORKS_SDK`.
- **Steam Linux Runtime** : `libsteam_api.so` et SDL3 compatibles avec la glibc du runtime, la JRE `jlink` (S4) ; l'overlay GL par
  `LD_PRELOAD` dans une JVM (d'autres jeux Java le font, à vérifier sur le nôtre).
- **Fil de la boucle bloqué** (chargement long sur le fil de l'interface) : les rappels attendent, sans dommage connu ; un succès
  débloqué juste avant un `SIGKILL` est perdu (la file n'a pas été pompée).
- **Abus des succès** (API de débogage, mods qui changent les armes) : la porte de §4.6 et Q-S2-6.
- **Auto-Cloud et chemins** : la racine suit `~/.local/share/dementia` ; Windows et macOS (plus tard) auront leurs propres racines ;
  un conflit entre deux machines est réglé par le client Steam au lancement (écriture atomique `SafeFiles` : jamais un fichier coupé).
- **Point ouvert pour S4 : `settings.json` dans le nuage embarque des réglages par appareil.** Auto-Cloud (Q-S2-3, `RUN.md` « Platform and
  the cloud ») envoie `settings.json` tel quel, or ce fichier tient `windowWidth` et `windowHeight`, `shadowQuality` et `hudScale` (et `antiAliasing`, `vsync`), qui sont ceux
  d'une machine : un bureau les pousserait sur le Deck (fenêtre de 1920 × 1080, ombres hautes, échelle de l'interface du bureau), contre §4.2
  (le Deck ne change que des valeurs par défaut, jamais au-dessus d'un réglage que le joueur a écrit : ici c'est son réglage, d'une autre
  machine, qui passerait au-dessus). **Format non changé en S2** ; options pour S4, à décider avant de publier la configuration Auto-Cloud :
  (a) séparer les réglages par appareil dans un second fichier hors du nuage (`display.json` : fenêtre, ombres, échelle, anticrénelage, synchro verticale), le
  reste (`mouseSensitivity`, volumes, difficulté des robots, et `keys.json`) restant synchronisé ; (b) exclure `settings.json` du nuage et ne
  garder que `keys.json` et `saves/`, sans rien changer au format, au prix de réglages de jeu (sensibilité, volume) à refaire sur chaque machine.
- **Deux sessions dans gale et dementia** (R4, R6bis, S1.7) : petits commits, `git pull --rebase`, jamais de poussée forcée ;
  `GaleContext` est touché par S1 et par S2.1 : se rebaser.

## 8. Questions

| # | Question | Options (recommandation d'abord) |
|---|---|---|
| Q-S2-1 | Où vit le module de services de plateforme ? | **(a) dans gale** : l'API et la nulle dans la base (paquet `platform`), Steam dans un module `gale-steam` en S3, pris en `runtime` par dementia seul ; la pompe et le rendu forcé sont dans la boucle, le choix copie `Backends`. (b) un **nouveau dépôt** `ePlatform` (API + nulle, puis `eplatform-steam`) : un dépôt de plus au manifeste, et un crochet de boucle à ajouter à gale quand même. (c) **dans dementia** (paquet + `dementia-steam`, l'esquisse du §7) : il faut alors un artefact d'API à part ou un jar ajouté au seul paquet, et la pompe passe par `Ewol.every`. |
| Q-S2-2 | Quels services dans le premier jet de S2 ? | **(a) succès, overlay, utilisateur et langue, appareil** : ce que S3 et le Deck demandent d'abord. (b) (a) plus statistiques et présence enrichie : plus d'API et un fichier de jetons de présence à tenir dès maintenant. (c) overlay et appareil seuls : le minimum pour livrer sur Steam, les succès plus tard. |
| Q-S2-3 | Quelle portée pour les sauvegardes dans le nuage ? | **(a) Steam Auto-Cloud** sur `settings.json`, `keys.json` et les futures `saves/` : aucun code, la configuration sur Steamworks ; ni `maps/` (régénérables ou lourdes), ni `mods/`, ni `logs/`. (b) l'API `ISteamRemoteStorage` derrière un `CloudFiles` de la plateforme : le jeu décide fichier par fichier et règle les conflits lui-même, portable vers d'autres boutiques. (c) pas de nuage au début. |
| Q-S2-4 | Qui définit la liste des succès ? | **(a) dementia, dans le code** : une énumération (identifiant = nom d'API Steam), les conditions dans le suivi, un tableau dans la doc que l'on recopie sur Steamworks. (b) un fichier de données `achievements.json` (identifiants, textes, icônes) lu par le jeu et un outil qui en tire les entrées Steamworks ; les conditions restent du code. (c) le site Steamworks fait foi, le jeu ne connaît que des chaînes. |
| Q-S2-5 | Prévoir d'autres boutiques (GOG Galaxy, Epic) dès maintenant ? | **(a) non, mais une API neutre** (aucun type de Steam) : une autre boutique sera un module de plus. (b) oui, concevoir aussi GOG Galaxy (SDK en C++ sans API C, à vérifier : il faudrait une cale native) et Epic (EOS, API en C, à vérifier). (c) une API taillée sur Steam (ses types, ses noms) : S3 plus simple, mais tout autre magasin la casse. |
| Q-S2-6 | Les succès restent-ils possibles avec des mods ou des fichiers de données du joueur ? | **(a) non** : succès seulement avec les données du jeu ; aussi jamais sous `--capture`, `--debug-api`, `--observe` ni au champ de tir. (b) oui, avec les mêmes exclusions sinon : un mod qui rend une arme dix fois plus forte les rend triviaux. (c) oui, mais le menu dit « succès désactivés » quand un mod change les armes, les personnages ou les robots, pas pour les sons ni les cartes. |

**Décisions (2026-12-09).** Les recommandations sont prises. Q-S2-1 (a) : le module vit dans gale, l'API et la nulle dans la base,
Steam plus tard dans `gale-steam`. Q-S2-2 (a) : succès, overlay et appareil, plus utilisateur et langue. Q-S2-3 (a) : sauvegardes dans
le nuage par Steam Auto-Cloud, sans code. Q-S2-4 (a) : la liste des succès est une énumération dans dementia. Q-S2-5 (a) : aucune autre
boutique maintenant, l'API reste neutre. Q-S2-6 (a) : aucun succès avec des mods ou des fichiers de données du joueur ; ils ne comptent
qu'avec les données du jeu, et jamais sous `--capture`, `--debug-api`, `--observe` ni au champ de tir.

## 9. Faits

Chaque sous-lot écrit ici ses commits, ses écarts avec ce texte, ce que ses vérifications ont montré et ce que le suivant doit savoir,
comme `SDL_S1.md` §7.

### S2.0 à S2.4 : faits (2026-12-09)

Faits des cinq sous-lots, écrits ensemble à la fin. Décisions Q-S2-1 à Q-S2-6 : les recommandations (§8). Commits gale : S2.0 `[FEAT]` API, nulle,
garde, enregistrement ; S2.1 `[FEAT]` ouverture, pompe, rendu forcé, fermeture (+ `RUNTIME.md`, `API.md`, `CLAUDE.md`) ; `[FEAT]` une ligne
`Platform: null closed`. Commits dementia : S2.2 `[FEAT]` pause de l'overlay ; S2.3 `[FEAT]` succès + `[DOC]` `RULES_PLATFORM.md` ; `[FEAT]` ligne
`Achievements on` ; S2.4 `[DOC]` liste Auto-Cloud (`RUN.md`, `PLAYER_README.md`).

**Écarts avec le texte, choix faits (le plus simple compatible avec le §2)**
- `Platform.onOverlay` rend une `Platform.Subscription` (étend `AutoCloseable`, `close()` sans exception) plutôt qu'un `AutoCloseable` nu.
- Le fournisseur ouvre un **`PlatformDriver`** (une `Platform` plus `pump()` et `close()`), pas une `Platform` : l'application ne voit jamais la
  pompe ni la fermeture ; gale les appelle par `Platforms.pump()` / `Platforms.close()` (statiques publiques, pour gale) sur la `GuardedPlatform`.
  Le pilote n'a ni file ni écouteurs : la garde tient la file des écritures, les écouteurs et compare `overlayActive()` à chaque pompe pour les appeler.
- `GuardedPlatform` : un identifiant n'est demandé qu'une fois (ensemble), ce qui borne la file ; une écriture sur la nulle (défaut ou repli) va
  droit à la ligne `DEBUG`, sans file ; après une défaillance la file est jetée et le pilote cassé est **fermé par la pompe suivante, sur le fil de la
  boucle** (un appel natif ne part jamais d'un autre fil, même quand la défaillance vient d'une lecture) ; un identifiant nul ou vide est ignoré.
- `Platforms` : `open()` ferme celle qui était ouverte et rouvre (plusieurs `Gale.run` dans un processus de test) ; après `close()`, `current()` rend la
  nulle sans rouvrir ; `install(PlatformDriver)` (tests et outils) ; `-Dgale.platform` invalide fait lever `GaleStartException` aussi à
  `Gale.platform()`. `Gale.run` ferme la plateforme quand aucune fenêtre ne s'ouvre. La pompe n'est appelée que dans l'état `RUNNING` ; la fermeture
  de `operatingSystemShutdown` ne dépend pas de `wasRunning`.
- Lignes de journal : `Platform: null` (ou `Platform: NOM (form factor F, language L)`) à l'ouverture, `Platform: NOM closed` à la fermeture
  (ajoutée pour que `smoke.sh` montre la fermeture), jamais le nom de l'utilisateur (`PlatformUser.toString()` ne l'imprime pas).
- `-Dgale.platform.formFactor` est lu par `FormFactor.effective` (garde et nulle) ; une valeur invalide : un `WARN`, ignorée.
- dementia : `AchievementTracker` est créé dans `GameScene.buildMatch` (donc aussi par le banc 3D, qui prend la nulle) par
  `AchievementTracker.start`, qui rend `null` (une ligne `INFO` `Achievements off: RAISON`) quand `AchievementGate` refuse ; sinon `Achievements on: the player
  is combatant N`. Les cinq succès restent ceux de l'exemple du §3 : `FIRST_BLOOD`, `HEADSHOT`, `MATCH_WON`, `PLACE_COMPLETED`, `ALL_SECRETS`. Un tir
  d'équipe et un suicide ne comptent pas ; `MATCH_WON` : `winnerId` = le joueur ou `winnerTeam` = `Team.name()` du joueur (nul : rien).
- `AchievementGate.customData` vient de `GameData.customized()` = `DataFiles.hasOverridesIn(UserData.directory(), GameData.FILES)` : un des sept fichiers
  de données existe dans un mod activé ou dans le dossier du joueur. **Un mod qui n'apporte que des fichiers `sounds/*.wav` n'est pas vu** (sans effet
  sur la partie).
- `OverlayPause` est créée par le constructeur de `GameScene` (sauf sous `--capture`, aucun abonnement) et fermée avec `MatchResources`. Un tour
  `ENDED` (entre deux manches) se met en pause ; `MATCH_OVER` non. `PlatformIsolationTest` interdit aussi de lire `PlatformUser` hors de gale.

**Ce que les vérifications ont montré**
- Réseau : la construction a eu besoin de `javazoom:jlayer` (Maven Central) pour `rosetta`, absent du `~/.m2` du poste ; dépôt Maven privé, copie de `~/.m2`.
- Filets GL à 0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`) : dementia 9 sur 9, ewol 24 sur 24, ege 6 sur 6 (et `widgetoff` contre `widget` dans sa borne habituelle).
- `smoke.sh` GL + AWT (arène avec pause, champ de tir) et `--backend=vulkan --window=sdl` (arène avec pause, lavapipe) : une ligne `Platform: null` à l'ouverture,
  une ligne `Platform: null closed` avant `Gale system Un-Init (END)` à l'arrêt propre (`stop` de l'API de débogage), aucun `hs_err`, aucune exception.
  Sans `--debug-api`, `Achievements on` au journal.
- Suites complètes, une fois chacune : gale **847** tests (395 + 207 + 150 + 95 : `gale`, `gale-null`, `gale-vk`, `gale-gl`), 0 échec, 1 ignoré (celui d'avant) ; dementia
  **3579** tests, 3 échecs, **sans lien avec S2** : `ShaderResourcesTest` (`surface.frag`, `terrain.frag`, `lampPalette.frag` : « cascade by view depth ») attend la boucle
  `cascadeFar = in_cascadeSplits[i]` de ege alors que `develop` d'ege (`d363d66`, `selectCascade` en ligne droite) écrit `cascadeFar = split2` : un test de dementia à
  mettre à jour avec ege, pas touché ici.
- Tests de S2 : gale 52 (`NullPlatformTest` 7, `RecordingPlatformTest` 4, `PlatformsTest` 19, `GuardedPlatformTest` 13, `PlatformLoopTest` 9), dementia 41
  (`OverlayPauseTest` 8, `AchievementTrackerTest` 17, `AchievementGateTest` 7, `PlatformIsolationTest` 5, `PlatformDeterminismTest` 3, plus `AudioIsolationTest` inchangé).
- Non lancés : `render-api-check.sh`, `sdl-input-check.sh` (aucun fichier de leur chemin n'est touché hors la boucle de `GaleContext`, couverte par `PlatformLoopTest`).

**Pour S3** : le pilote Steam implémente `PlatformDriver` (la pompe lit le dispatch manuel, `overlayActive()` rend le dernier état lu) ; il n'a ni file ni écouteurs
à tenir. `unlockAchievement` du pilote ne reçoit que des identifiants uniques, sur le fil de la boucle. Le comportement de la pause à la fermeture de l'overlay reste à
juger à l'essai.

### S2 : corrections (2026-12-09)

Revue du lot S2, onze points corrigés, chacun dans son commit avec son test (gale `219c2fa` à `536f023` et le point 10 ; dementia `5044629c` à `14c40a64`).

**Un défaut**
- **Les succès du lieu et des secrets comptaient dans tous les modes, et pour un robot.** `GameScene` installe le lieu de toute carte qui en a un :
  une mêlée sur `k0_keep` débloquait `PLACE_COMPLETED` à la zone de sortie, et le ramassage d'un robot (`take:` joue pour tout combattant,
  `GameWorld.publishTaken`) comptait pour `ALL_SECRETS` du joueur. `LevelLogic.Trigger` porte désormais le combattant qui l'a causé (`by`, hors
  de l'égalité : les règles comparent le genre, le nom et l'état), les changements d'état de ses actions le transmettent, `SecretFound.finderId`
  et `PlaceCompleted.finderId` le disent (-1 : un minuteur, une porte qui se referme seule). `AchievementTracker.start(…, campaign, gate)` ne
  compte ces deux événements que dans la campagne et que pour le joueur ; `ALL_SECRETS` = les secrets que le joueur a trouvés lui-même. Les trois
  autres (`FIRST_BLOOD`, `HEADSHOT`, `MATCH_WON`) étaient déjà ceux du joueur (le tueur ou le vainqueur est son combattant ou son équipe) : tests ajoutés.

**Risques**
- `Platforms.open()` garde la plateforme déjà ouverte et non finie (les tests partent de `reset()`) ; `current()` ne rouvre plus rien et rend la
  nulle avant `open()` (`Gale.platform()` ne lève donc plus de `GaleStartException`, §2.4) ; `close()` marque `ended` avant d'oublier puis de fermer, un écouteur
  de la fermeture qui appelle `Gale.platform()` trouve la nulle ; `providers()` passe par `ServiceLoader.stream()` : un fournisseur qui ne se charge
  pas est passé avec un `WARN` donnant la raison, sauf si `-Dgale.platform` le nomme (échec dur comme avant, `IllegalArgumentException`, donc
  `GaleStartException` dans `Gale.run`) ou si l'entrée en défaut ne dit pas laquelle elle est.
- dementia, porte (Q-S2-6, « données du jeu seulement ») : `AchievementGate` refuse aussi une carte que le jeu n'a pas faite
  (`GeneratedMaps.isGenerated` : le tag `generated` que tout générateur écrit ; les cartes livrées ne sont pas des fichiers, un générateur les écrit
  dans `maps/` depuis les ressources, une carte de l'éditeur ou d'un joueur n'a pas le tag) et `--loadout`.

**Détails**
- `GuardedPlatform.fire()` attrape `Exception` ; une `Error` est journalisée, et rethrown si c'est une `VirtualMachineError` (mémoire, pile), contenue sinon.
- `PlatformDeterminismTest` branche `OverlayPause` (le monde n'avance pas pendant la pause, puis le joueur reprend) et publie `SecretFound` et
  `PlaceCompleted` avec un suivi de campagne ; la javadoc du dernier test de `PlatformIsolationTest` parlait de mods, elle dit les horloges ;
  `RULES_PLATFORM.md` dit où le suivi est abonné (avant l'écouteur de la scène, pas après tous).
- **Écart avec la décision Q-S2-3 (point ouvert pour S4, §7)** : `settings.json` dans Auto-Cloud embarque des réglages par appareil (fenêtre, ombres,
  échelle de l'interface) ; format non changé, options décrites au §7.

**Vérifications** : filets GL à 0 pixel, dementia 9 sur 9 ; `smoke.sh` GL + AWT (champ de tir, `--debug-api=0`, `stop`) : une ligne `Platform: null` à l'ouverture,
une `Platform: null closed` à l'arrêt, aucun `hs_err` ; suites complètes une fois : gale **858** tests (406 + 207 + 150 + 95), 0 échec, 1 ignoré ; dementia
**3594** tests, 0 échec (les trois `ShaderResourcesTest` sont réparés par l'autre session, `8095153f`).
