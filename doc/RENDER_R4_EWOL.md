# Lot R4.2 : ewol dessine ses fenêtres par l'API de rendu

Date : 2026-12-07. Document de conception, à relire **avant tout code**. Il prolonge `RENDER_R4.md` (R4.1 et R4.3) et
`RENDER_R4_GAME.md` (R4.4 et R4.5, faits) pour le lot que les deux renvoient à plus tard : ewol, qui dessine encore toutes ses
fenêtres par la façade `OpenGL`, et ce qu'ege, dementia et les éditeurs font aujourd'hui pour lui rendre son état. Ce que ces deux
textes décident n'est pas rediscuté : Q-R4-1 à Q-R4-5 (graphe de passes dans ege, un seul point de conversion vers [0, 1], loader3d
décrit et ege construit, `scene-check`) ; Q-R4-6 à Q-R4-10 (comptes exacts par sous-lot, chaque pixel rangé dans une classe, montré,
puis les références réenregistrées dans un commit à part après accord ; le brouillard reste une passe de dementia ; le banc 3D ; aucun
repli de la façade dans les dessinateurs de dementia ; scènes `scope` et `underwater`) ; D1 à D7 (SDL3 pour le jeu, éditeurs en AWT
et GL, GL 4.5 au moins, gale-vk par FFM). Le chantier de refonte d'ewol est fini : l'utilisateur a confirmé le 2026-12-07 qu'ewol est
ouvert à ce lot. Les chemins `module/…:ligne` renvoient à `develop` au 2026-12-07 : gale `4d76f36`, ewol `28611b1`, ege `2759667`,
dementia `01a83ea7`, eMapFactory `01e9052`, eMapFactoryZeroK `4c3163d`, eMapRender `89fa552`.

> **Historique (R4.6h, 2026-12-08)** : la façade `OpenGL`, `GlInterop` et les ressources héritées dont ce document parle sont supprimées (`RENDER_R4_EDITORS.md` §7).

**Pourquoi un fichier à part.** `RENDER_R4.md` (760 lignes) et `RENDER_R4_GAME.md` (889) dépassent ce que l'outil de lecture rend
d'un coup, et leurs faits grandissent en fin de fichier : deux sessions qui y ajoutent se gênent à chaque rebase. R4.2 touche cinq
dépôts (gale, ewol, ege, dementia, eMapFactory) et aura ses propres faits (§10). `RENDER_R4_GAME.md` §4.2 dit ce que dementia attend
de R4.2 ; ce texte y répond.

## 0. En bref

- **Inventaire** : ewol **132 `OpenGL.` / 0 `GlInterop.` / 141 cachés** (méthode du cliquet de dementia ; ewol n'a pas encore de
  cliquet de façade, les anciens textes disaient ≈ 104) dans 15 fichiers : l'état de la frame (`Window`, 31), le découpage et les
  matrices de chaque widget (`Widget`, `OverlayMotion`, `ScrollableWidget`, `Popover`, `WidgetInspector` : 21) et six compositings
  (80) qui dessinent tout : formes, texte et ses effets, images, SVG, icônes, images du thème. 4 programmes vivants en dialecte
  hérité (`color3`, `textured3D`, `text`, `textEffect`), 5 paires mortes. Ailleurs, pour ewol : ege **39 `OpenGL.` + 1
  `GlInterop.`** (`Ege3DSceneWidget` 10, `ViewPass` 8 + 1, `LabView` 21), dementia **43** (`GameSceneWidget` 8, `InsetRenderer` 18,
  `LabView` 10, `GlBridge` 7), eMapFactory un appel d'ewol par la façade (`BillboardText3D`). Restitutions par frame dans le jeu :
  `village_day` 4, `night_fog` 5, `range` 9.
- **La cible** : une passe de fenêtre par frame, **en segments** : le premier efface (couleur de fond, profondeur 1) là où `Window`
  efface aujourd'hui, les suivants chargent ; une passe étrangère (vue 3D, vignettes, labo) **l'interrompt d'elle-même** (passe
  interruptible de gale), le dessin suivant d'ewol la rouvre (§2.1, Q-R4-15). Chaque widget garde son viewport (son découpage) et ses
  matrices, calculés comme aujourd'hui, plus un scissor ; 4 programmes natifs, un pipeline par programme et par cible (et un avec
  profondeur pour les éditeurs), mélange `ALPHA` (l'alpha de la fenêtre à part, Q-R4-17), sans profondeur ; tampons de sommets
  d'ewol gardés d'une frame à l'autre ; atlas des polices déjà sur l'API.
- **Pixels** : **0 px sous GL à chaque sous-lot, texte compris** (Q-R4-12) : mêmes matrices, même ordre de produit dans les
  shaders, même troncature du viewport, même atlas, mêmes échantillonneurs. Deux états que la façade laisse traîner et que l'API n'a
  pas sont à prouver d'abord par la sonde : le culling qu'allume une texture RGB (`gale/…/ResourceTexture2.java:186-188`) et le
  dither qu'ewol coupe à chaque frame (`ewol/…/Window.java:1006`).
- **Filets d'abord (R4.2a)** : des images de référence d'ewol (≈ 16 scènes : thèmes, texte et effets, images, découpage, surcouches,
  voile flou, échelle 1,5), une scène `widget` d'ege (une vue 3D dans une fenêtre d'ewol), une scène `pause` de dementia (pop-up
  sur la 3D), le cliquet de façade d'ewol ; enregistrés sur le code d'avant (Q-R4-16).
- **Sous-lots** : R4.2a (filets), R4.2b (contexte de dessin d'ewol, passe interruptible), R4.2c (formes), R4.2d (images), R4.2e
  (texte), R4.2f (fin de la façade dans ewol, voile), R4.2g (ege), R4.2h (dementia), R4.2i (Vulkan : images d'ewol et 8 des 9
  scènes de dementia, la moitié de R6.10).
- **Après R4.2** : dementia à 0 `OpenGL.`, ewol à 10 (`FacadeHandOff` et `drawMatrix`, jusqu'à R4.6, mesuré en R4.2f et R4.2g) ; `GlBridge`, `handToFacade`, `clearFacadeView` et l'usage de
  `GlInterop.currentTarget` par ege partis ; 0 restitution par frame dans le jeu. La façade ne sert plus qu'aux éditeurs (leur
  `onDrawScene`, AWT et GL, jusqu'à R4.6), au `WaterPlane` d'eMapRender et aux replis hérités d'ege, tous sous GL.
- **Questions** Q-R4-11 à Q-R4-18 (§9) : éditeurs, règle de pixels, ordre avec S1.7, repli de la façade dans ewol, modèle
  d'imbrication, filets, alpha de la fenêtre sous Vulkan, outils de shaders au build d'ewol.

## 1. Inventaire (develop, 2026-12-07)

### 1.1 Compteurs

Méthode du cliquet de dementia (`FacadeRatchetTest`) : commentaires, chaînes et blocs de texte retirés, imports écartés,
`(?<![\w$])OpenGL(?:\.|::)` et `GlInterop` comptés ; le compteur caché = imports de `gale.backend3d` + mentions de
`ResourceProgram`, `ResourceVirtualArrayObject`, `VertexArray`, `ResourceColored3DObject` + appels par nom des programmes. Mesuré
par un script de scratch qui la reproduit, sur `src/main`.

| Dépôt | `OpenGL.` | `GlInterop.` | caché | cliquet commis |
|---|---|---|---|---|
| ewol | **132** | 0 | **141** | aucun (seul `LwjglImportRatchetTest` ; ewol n'importe rien de LWJGL, `Widget.java:1139` est une chaîne) |
| ege | 61 | 2 | 73 | `FacadeRatchetTest` 61 / 2 / 73 |
| dementia | 43 | 0 | 20 | `FacadeRatchetTest` 43 / 0 / 20 |
| eMapRender | 3 | 0 | 24 | le repli de `ComponentRenderTerrain` |
| eMapFactory | 2 | 0 | — | `ToolMapHeight:1489` (`blendFuncAuto`), `BillboardText3D:77` (`getCameraMatrix`) ; `ResourceColored3DObject` dans 12 fichiers |
| eMapFactoryZeroK | 2 | 0 | — | `ToolMapHeight:1490` ; `ResourceColored3DObject` dans 16 fichiers |
| gale (la façade elle-même) | 180 | 21 | — | — |

ewolmaterialdesign, esvg, eArchi et eFlora n'appellent pas la façade (copies partagées).

### 1.2 ewol : la façade, fichier par fichier

| Fichier | `OpenGL.` | caché | Où | Ce que c'est |
|---|---|---|---|---|
| `widget/Window.java` | 31 | 1 | `sysDraw:1005-1024`, `systemDraw:1038-1040`, `drawLayers:1076-1078` | l'état de la frame : viewport de la fenêtre, 7 drapeaux coupés (dither, pochoir, test alpha, brouillard, texture 2D, profondeur, culling), mélange et `blendFuncAuto`, matrice de base ; effacement couleur et profondeur ; mélange rétabli après le widget principal (« il a pu changer le mélange et la profondeur pendant sa 3D ») |
| `widget/Widget.java` | 4 | 1 | `drawInClip:3236-3240` | projection orthographique du découpage (−500, 500) et caméra (`scale(zoom) × translate`) de chaque widget, par `push` / `pop` |
| `internal/OverlayMotion.java` | 2 | 1 | `setViewPort:168, 171` | le viewport de chaque widget = son découpage ; pendant l'animation d'une surcouche, mis à l'échelle autour de son centre en flottants (tronqués par la façade) |
| `widget/ScrollableWidget.java` | 6 | 1 | `systemDraw:652-682` | modes `CENTER` et `GAME` : viewport du widget entier, projection pré-multipliée sur le CPU (en `CENTER`, le widget se dessine deux fois : bizarrerie gardée telle quelle) |
| `widget/meta/Popover.java` | 4 | 1 | `505-509` | la flèche de la bulle |
| `widget/debug/WidgetInspector.java` | 5 | 1 | `229-243` | viewport de la fenêtre, contour et texte de l'inspecteur |
| `compositing/CompositingDrawing.java` | 8 | 13 | `draw:371-386` | les formes (`color3`) : tout `CompositingGC`, boîtes, dégradés, neuf-tranches, traits ; le fond des textes |
| `compositing/CompositingText.java` | 29 | 51 | `drawDepth:186-214`, `drawMatrix:236-272`, `drawWithEffects:680-719` | le texte (`text`) et ses effets en plusieurs dessins (`textEffect` : ombres, contour, lueur) ; `drawMatrix` avec test de profondeur pour les éditeurs |
| `compositing/TextBase.java` | 0 | 11 | `71`, `83`, `491-499`, `724-742` | programmes, VAO, uniforms par nom |
| `compositing/CompositingImage.java` | 13 | 15 | `draw:113-145` | images (`ResourceImage`, `ResourceTextureFile`), mélange gardé et rendu (`wasBlending`) |
| `compositing/CompositingSVG.java` | 10 | 15 | `draw:118-139` | SVG rastérisés dans une `ResourceTexture2` |
| `compositing/CompositingIcons.java` | 10 | 15 | `151-170` | icônes (atlas `IconAtlas`) |
| `compositing/CompositingTextured.java` | 10 | 11 | `191-208` | images du thème (`ResourceThemeImage` : plus proche ou linéaire, répétition) |
| `compositing/Compositing.java` | 0 | 3 | — | la base : `matrixApply`, `applyOpacity` (`in_opacity` = `OverlayMotion.opacity()`) |
| `widget/BackdropRenderer.java` | 0 | 1 | — | déjà sur l'API (§1.3) |

En plus du cliquet : **33 appels de dessin sur les ressources de gale** (`bindForRendering`, `unBindForRendering`, `renderArrays`,
`getRendererId`) dans les six compositings.

### 1.3 La frame d'ewol aujourd'hui

1. La boucle de gale (`GaleContext`, ≈ 600-700) : `onRegenerateDisplay` (les widgets refont leurs compositings et les `flush()`),
   `beginDeviceFrame()`, `resourceManager.updateContext()` (envois des tableaux de sommets, des textures, de l'atlas des polices),
   `application.onDraw` → `EwolContext.onDraw:351` → `Window.sysDraw:1002`, puis `flushFacade()`, `captureWindow(frame)`, fin de frame.
2. `Window.sysDraw` pose l'état de la façade (tableau ci-dessus), `systemDraw` met d'abord à jour le voile flou s'il en faut un, puis
   efface (1038-1040), dessine les calques (`drawLayers` : widget principal, anneau de focus, panneaux flottants, pop-ups par
   `OverlayMotion.draw`), les fantômes, les bulles, les notifications, l'infobulle, le glisser-déposer, l'inspecteur.
3. Chaque widget : `Widget.systemDraw` → `clipOf` → `drawInClip:3224` : viewport = découpage, projection orthographique du
   découpage, caméra du défilement et du zoom ; ses compositings lisent P et V sur la pile de la façade (`getMatrix`,
   `getCameraMatrix`), T = leur `matrixApply`. Les 4 programmes calculent `gl_Position = P * V * T * pos`.
4. **Tous les dessins d'ewol** : mélange `SRC_ALPHA, ONE_MINUS_SRC_ALPHA` sur la couleur et l'alpha (`blendFuncAuto`, égal à
   `BlendState.ALPHA`), sans test de profondeur (`draw()` = `draw(true)` ; le seul `draw(false)`, `WidgetInspector.java:241`, est un
   texte, qui ignore le drapeau), triangles, sans culling. `drawDepth` du texte allume le mélange sans poser la fonction : il prend
   celle que `Window` a posée. Seul `drawMatrix(modèle, true)` teste la profondeur : `eMapFactory/…/BillboardText3D.java:104`.
5. **Sommets** : un `ResourceVirtualArrayObject.createDynamic()` par compositing ; `flush()` le confie au gestionnaire, qui l'envoie
   au prochain `updateContext`, avant les dessins de la frame, dans des `GpuBuffer` du périphérique (en place quand ils suffisent,
   `ResourceVirtualArrayObject.java:284-299`). Les données sont déjà dans l'API ; seul le dessin passe par la façade.
6. **Textures** : `ResourceTexture2` (gale) fait déjà son `GpuTexture` par le périphérique et donne son `samplerDesc()`.
   `ResourceTexturedFont` en hérite : 4 styles dans les canaux (normal dans l'alpha, italique, gras et gras italique dans R, G, B ;
   `text.vert` choisit par la partie entière de `in_textureCoords.x`), glyphes 0x20-0x7E chargés d'emblée, les autres ajoutés à la
   demande (`addGlyph:329`), la hauteur doublée quand l'image est pleine (`:368`), toute l'image renvoyée à la frame suivante
   (`flush:408`). `ResourceThemeImage` : filtre et répétition (`:114`).
7. **Le voile flou** (`BackdropRenderer`, déjà sur l'API) : seulement si `FacadeMode.api() == OPENGL` ; passe hors écran
   `ewol.backdrop` (RGBA8 de la taille de la fenêtre, `CLEAR`, sans profondeur) où les widgets sous la pop-up se dessinent **par la
   façade, dans la passe de l'API** ; deux blits `LINEAR` (½, ¼), `readback`, flou gaussien sur le CPU (`BackdropBlur`) ;
   `if (!ticket.isReady()) return null` (toujours vrai sous Vulkan, où un ticket n'est prêt qu'en fin de frame) ; une vue 3D sous la
   pop-up ouvre sa propre passe → exception de passe imbriquée → `refused`, voile uni pour toujours.
8. **Pixels** : la géométrie des widgets est en pixels du framebuffer (`px(logique) = logique × Ewol.getUiScale()`,
   `Widget.java:519`, `Ewol.java:46-90`).

### 1.4 Les shaders d'ewol (`ewol/src/resources/resources/ewol/data/`)

| Programme | Dialecte | Utilisé par | Uniforms |
|---|---|---|---|
| `color3` | `400 core`, `varying`, `#ifdef GL_ES` | `CompositingDrawing:533-534` | P, V, T, `in_opacity` |
| `textured3D` | `400 core`, `texture2D`, `gl_FragColor` | images, SVG, icônes, images du thème | P, V, T, `in_texID`, `in_opacity` |
| `text` | `400 core`, `texture2D` | `TextBase:71` | P, V, T, `in_texID`, `in_texWidth`, `in_texHeight`, `in_opacity` |
| `textEffect` | `400 core`, boucles, `discard` | `TextBase:724-742` | les mêmes + `u_offset`, `u_kind`, `u_dilate`, `u_sigma`, `u_reach`, `u_color`, `u_clip` |
| morts : `color`, `textured`, `textured3D2`, `texturedDF`, `texturedNoMaterial` (10 fichiers, sans `#version`) | — | aucune référence dans aucun dépôt | — |

Les shaders de thème (`theme/shape/*`, `aaRenderShape`) sont déjà partis avec la refonte d'ewol (`f51532e`, `9c8bafd`) : il n'y a plus
de shader de thème, les formes du thème passent par `CompositingDrawing`. `RENDER_API.md` §5.3 mesurait : des 17 paires d'ewol, 2
seulement compilaient en SPIR-V ; il en reste 4, toutes à réécrire en natif.

### 1.5 Ce que les autres font pour ewol

| Où | `OpenGL.` | Ce que c'est | Après R4.2 |
|---|---|---|---|
| ege `widget/Ege3DSceneWidget.java:150-174` | 10 | `push`, projection, viewport `(0, 0, taille)` **relatif au widget**, effacement et test de profondeur, `pop` ; la vue a le rectangle `new PixelRect(0, 0, taille)` (`sceneView:131`) | rectangle absolu donné par ewol ; le bloc gardé pour les sous-classes qui dessinent par la façade (éditeurs) jusqu'à R4.6 |
| ege `render/ViewPass.java:94, 98-102, 371-375, 518` | 8 + 1 `GlInterop.` | ouverture sur `GlInterop.currentTarget` (cadre et viewport de la façade) ; `afterPass` (`blendFuncAuto`, `updateAllFlags`) ; `clearFacadeView` ; `handToFacade` (plus aucun appelant) | partis : la passe s'ouvre sur `frame.window()` et le rectangle, sous GL aussi |
| ege `lab/LabView.java:812-902` (+ `clearFacadeView` `:854`) | 21 | la vue 3D du kit de labos (eFlora, eArchi) : caméra d'ewol gardée, projection, viewport, scissor, profondeur, caméra et mélange rendus | passe interrompue, rectangle d'ewol, rien à rendre |
| dementia `scene/GameSceneWidget.java:269-292` | 8 | caméra d'ewol gardée (269), profondeur coupée et effacée (274-275), caméra rendue (276), mélange pour les vignettes (281-282), `ewolViewport()` lit le viewport de la façade (292) | rectangle d'ewol |
| dementia `render/GlBridge.java:41-87` | 7 | matrices et viewport de la façade, `push` / `pop`, test de profondeur pour les replis d'ege (`renderEnvironment:87`) | supprimé |
| dementia `render/inset/InsetRenderer.java:203-232, 345-346, 364, 437-441, 457` | 18 | sauvegarde et restitution de l'état d'ewol autour des vignettes | supprimés |
| dementia `lab/LabView.java:368-442` | 10 | labo de carte : même schéma que la vue du jeu | supprimés |
| dementia `scene/SceneFrame.java:358-367, 385, 405` | 0 | appels de `GlBridge` et de `clearFacadeView` ; `Supplier<PixelRect> fogViewport` lit le viewport d'ewol | le rectangle de la passe |
| eMapFactory `ApplScene.java:468` (`onDrawScene`), ZeroK `EgeScene` | — | dessins des éditeurs par la façade, dans la `ViewPass` | inchangés jusqu'à R4.6 |
| eMapFactory `tools/BillboardText3D.java:77, 104` | 1 | étiquettes 3D : `CompositingText.drawMatrix(modèle, true)` sur la caméra de la façade, fond par `ResourceColored3DObject` | texte par l'API dans la passe de la vue (Q-R4-11), fond à la façade jusqu'à R4.6 |

**Un défaut d'aujourd'hui** : `Ege3DSceneWidget` pose le viewport `(0, 0, taille)` et la vue le rectangle `(0, 0, taille)`, sans
l'origine du widget. La 3D n'est juste que si le widget est au coin bas-gauche de la fenêtre : c'est le cas du jeu (plein écran) et,
semble-t-il, des éditeurs (barre en haut, panneau à droite), à vérifier à l'exécution. Le découpage d'ewol est aussi ignoré (un widget
3D à moitié caché par son parent dessine quand même tout son rectangle). R4.2 donne le rectangle absolu : rien ne change pour un
widget au coin, le reste est corrigé.

### 1.6 Ce que les filets voient aujourd'hui

| Filet | Ce qu'il voit d'ewol | Manque |
|---|---|---|
| tests d'ewol (`lourd mvn test`) | rien de dessiné : `HeadlessUi` ne dessine pas ; `SoftwareRaster` lit les triangles de `CompositingDrawing` (champs `outTriangles`, `outColors`) | tout pixel |
| `ImageRenderTest` (Xvfb, GL réel) | une image à parties transparentes après du texte et des boîtes, tolérance 6 niveaux | le reste |
| `ewol/tools/author-render.sh` | les widgets d'un auteur (dont un qui remplace le dessin système comme la 3D d'ege), pixels à des endroits connus | images entières |
| dementia `reference-images.sh` (8 scènes, compte exact) | le menu principal (`menu`), le HUD (`village_day`, `night_fog`, `range`…), les repères des vignettes (`range`), la lunette, le voile sous l'eau | un seul thème, pas de pop-up sur la 3D, ni effets de texte, ni SVG, ni surcouche animée |
| dementia `smoke.sh --lab`, labo d'armes (6 captures) | labo de carte (`building`, `roofless`), labo d'armes | — |
| ege `scene-check`, dementia `scene-bench` | rien : sans ewol | — |
| ege `lab-smoke.sh` | les labos du kit (eFlora, eArchi) : captures horodatées | comparaison exacte |
| gale `render-api-check.sh` | la grille de l'API, GL et Vulkan | — |

Personne ne voit : les thèmes clair, sombre et médiéval d'ewol ; texte en gras, italique et effets ; SVG teintés, icônes ; découpage
d'un défilement ; surcouche figée en pleine animation (viewport flottant) ; bulle et sa flèche ; voile flou ; inspecteur ; échelle
d'interface différente de 1 ; un glyphe hors de 0x20-0x7E (atlas qui grandit) ; une vue 3D d'ege dans une fenêtre d'ewol.

## 2. La cible

### 2.1 La passe de fenêtre et l'imbrication (la question clé)

Les règles de gale ne changent pas : pas de passe dans une passe (`FrameRules.java:89-90`), pas de copie dans une passe, la fenêtre
chargée d'une passe à l'autre (sous Vulkan, l'image MSAA 4 à nous, résolue dans la swapchain à `Frame.close()`). Les vues 3D (ege
`ViewPass`, dementia `SceneFrame`, les vignettes, les labos) ouvrent leurs propres passes, dont certaines sur la fenêtre. ewol ne peut
donc pas les contenir : il **s'interrompt** autour d'elles.

**Modèle retenu (Q-R4-15 (a)) : une passe de fenêtre en segments.**

- Le **premier segment** s'ouvre à l'effacement de la fenêtre (là où `Window.systemDraw:1038-1040` efface aujourd'hui, après la mise
  à jour du voile) : `LoadOp.CLEAR` couleur (le fond de la fenêtre) et profondeur (1), sur `frame.window()`. Il s'ouvre toujours, même
  si une vue 3D vient d'abord : sans lui, la fenêtre de Vulkan serait chargée sans avoir été écrite.
- Les **segments suivants** s'ouvrent paresseusement, au premier dessin d'ewol après une interruption : `LOAD` / `STORE` couleur et
  profondeur, viewport, scissor, pipeline et sets reposés (rien ne survit à une passe).
- **L'interruption est automatique** : gale ajoute la *passe interruptible* (R4.2b). Une passe ouverte avec un interrupteur
  (`RenderPassDesc` le porte) est terminée par `FrameRules` quand un `beginPass`, un `blit`, un `readback` ou une copie est demandé
  pendant qu'elle est ouverte, l'interrupteur appelé (le propriétaire note qu'elle est suspendue), au lieu de lever l'exception. Les
  autres passes gardent la règle. Ni `ViewPass`, ni `SceneFrame`, ni un widget d'auteur n'ont à connaître ewol ; ewol garde aussi un
  `UiFrame.suspend()` explicite. La passe de fenêtre d'ewol ne résout jamais elle-même : rien n'empêche de la suspendre.
- La passe du **voile** n'est pas interruptible : une vue 3D sous une pop-up lève l'exception d'aujourd'hui, le voile reste uni
  (`refused`), à l'identique.

Une frame du jeu (`range`) ressemblerait à ceci :

```
[ewol.window #1] CLEAR   fond de la fenêtre, widgets avant la vue
   ── interrompue par SceneFrame.draw (le premier beginPass) ──
[ombres ×3] [scène] [brouillard]          passes d'ege et de dementia (RENDER_R4_GAME.md §3.1), inchangées
[ewol.window #2] LOAD    HUD (HudRenderer : CompositingGC, CompositingText)
   ── interrompue par frame.drawInsets ──
[vignettes ×2 + leur brouillard]
[ewol.window #3] LOAD    repères des vignettes (InsetHud), pop-ups, bulles, notifications, infobulle
Frame.close              (Vulkan) résolution MSAA, présentation
```

Trois segments par frame dans le jeu, un dans le menu. Sous Vulkan avec 4 échantillons, chaque reprise charge et range l'image MSAA
(≈ 16 Mo par sens à 960 × 540, ≈ 66 Mo à 1920 × 1080) : un coût de bande passante, pas de pixels, mesuré en R4.2i. Le modèle (b)
(une phase de préparation qui fait les passes hors écran avant la passe de fenêtre, la 3D dessinée dans la passe d'ewol par
`clearDepth(rect)`) en économiserait, mais découpe `SceneFrame` et les vignettes : plus tard, si la mesure le demande.

**Donner sa passe.** Un widget qui dessine seulement sur la fenêtre par l'API (un auteur, une jauge à soi) demande `UiFrame.pass()` :
la passe ouverte, viewport et scissor de son découpage posés. ewol repose son état à son dessin suivant.

### 2.2 Le contexte de dessin d'ewol (`UiFrame`)

Une classe d'ewol (`org.atriasoft.ewol.render.UiFrame`), faite par `Window.sysDraw` pour chaque frame à partir de
`context.getFrame()` et `getRenderDevice()`, courante pendant le dessin (`UiFrame.current()`, fil de rendu seulement, comme
`ViewPass.current()`). Elle porte :

- **la cible** : la fenêtre, ou une cible hors écran que le voile empile (`UiFrame.into(target, rect, Runnable)`) ;
- **la portée** du widget en cours : viewport (le découpage, flottant tronqué comme aujourd'hui), scissor, P, V, opacité ;
  `drawInClip`, `ScrollableWidget`, `Popover`, `WidgetInspector` et `OverlayMotion.setViewPort` la posent au lieu de la façade, avec
  les **mêmes matrices calculées au même endroit** ; la portée se rend en sortie (remplace `push` / `pop`) ;
- **le rectangle du widget** en pixels du framebuffer (`widgetRect()`, `clipRect()`), que lisent les vues 3D (§2.11) ;
- **la passe** (§2.1) et l'état reposé à chaque segment ;
- jusqu'à R4.2f, **un pont vers la façade** (comme `GlBridge` dans dementia) : tant qu'un compositing dessine encore par la façade,
  la portée est recopiée dans la façade (viewport, `setMatrix`, `setCameraMatrix`), ses dessins entrent dans la passe de l'API (permis
  sous GL, `RENDER_API.md` §4). Le pont est compté par le cliquet et part en R4.2f.

`Window.sysDraw` ne pose plus d'état global : l'état de chaque dessin est celui de son pipeline. Les sept drapeaux coupés à chaque
frame n'ont plus lieu d'être, sauf deux dont l'effet doit être prouvé nul d'abord (§7) : le dither (le backend GL de l'API ne le
gère pas : gale le coupe une fois à la création du périphérique GL, R4.2b) et le culling hérité d'une texture RGB.

### 2.3 Découpage : viewport et scissor

- **Le modèle d'aujourd'hui est gardé** (Q-R4-12 (a)) : un viewport par widget, égal à son découpage, et sa projection
  orthographique du découpage. Le même calcul donne les mêmes sommets en coordonnées fenêtre, au bit : c'est ce qui permet 0 px. Le
  viewport flottant d'une surcouche animée (`OverlayMotion:171`) est tronqué en entiers comme la façade le fait (`OpenGL.java:1664`).
- **Plus un scissor** = viewport ∩ aire de la passe : la règle de gale l'exige dans l'aire (`PassRules.java:562-565, 619`), Vulkan
  aussi. Les triangles étant déjà coupés au viewport, il ne change aucun pixel ; il garde Vulkan sûr quand une surcouche glisse hors
  de la fenêtre (un viewport à origine négative est permis, `PassRules.java:568-573`).
- **Un viewport vide est refusé** par gale (`PassRules.java:549-555`), accepté par GL : un widget de découpage nul est déjà sauté
  (`Widget.java:3207`), un viewport d'animation réduit à 0 doit l'être aussi.
- L'autre modèle (une projection de toute la fenêtre, le découpage par le scissor seul, une portée par frame) simplifierait ewol
  mais déplace les arrondis (bords à un demi-pixel près) : option (b) de Q-R4-12, non recommandée.

### 2.4 Pipelines et shaders natifs

- **Quatre programmes natifs** (`#version 450`), jumeaux des quatre vivants, mêmes noms de base suffixés (`color3Native`…), sources
  dans `ewol/src/resources/resources/ewol/data/`, construits par les exécutions `shader-check` et `shader-build` du `pom` d'ewol comme
  ege et dementia (Q-R4-18) ; l'hérité est supprimé dans le commit qui porte son jumeau (pas de repli, Q-R4-14) ; les 10 fichiers
  morts partent en R4.2b.
- **Disposition** : set 1 = la texture et son échantillonneur (`samplerDesc()` de la ressource) ; set 2 = bloc `Draw` dans l'anneau :
  **P et V**, écrits une fois par portée et retrouvés par les dessins suivants (comme `ShapeRenderer` d'ege) ; `textEffect` y ajoute
  ses paramètres (`u_offset`, `u_kind`, `u_dilate`, `u_sigma`, `u_reach`, `u_color`, `u_clip`), un bloc par passe d'effet ; push
  constants : **T** (64 o), l'opacité, la taille de la texture (`in_texWidth`, `in_texHeight`) : ≤ 80 o. Pas de set 0 (la vue de la
  3D). `RENDER_API.md` §2.7 prévoyait « une MVP pré-multipliée en push constants » pour ewol : non, le produit `P * V * T * pos` reste
  dans le shader, dans cet ordre (pré-multiplier change les derniers bits ; trois matrices font 192 o, plus que 128).
- **Profondeur** : P passe par le point de conversion unique (`ClipSpace.zeroToOne`, Q-R4-2), qui ne touche que la ligne z : x et y
  restent au bit. Sans test ni écriture de profondeur, z ne sert qu'au découpage du volume (z de −500 à 500 dans une projection de −500
  à 500) : rien ne change.
- **Pipelines** (`device.pipeline(état, nom)`, en cache) : `ewol.shape` (`color3Native`), `ewol.image` (`textured3DNative`),
  `ewol.text` (`textNative`), `ewol.textEffect` (`textEffectNative`), tous triangles, sans culling, `DepthState.OFF`, mélange de la
  cible (§3.2, Q-R4-17 : `ALPHA` hors écran ; sur la fenêtre, `ALPHA` pour la couleur et `ONE, ONE_MINUS_SRC_ALPHA` pour
  l'alpha) ; plus `ewol.text.depth` (test `LESS`, écriture) pour `drawMatrix` des éditeurs (**depuis R4.6f : `LEQUAL` sans écriture**, Q-R4-20 appliquée, voir `RENDER_R4_EDITORS.md` §6 et §7). Neuf pipelines au plus (quatre
  programmes × deux mélanges, plus celui des éditeurs), faits au premier dessin qui les demande.

### 2.5 Texte et atlas des polices

- L'atlas est déjà une `GpuTexture` (`ResourceTexture2`). Les glyphes ajoutés pendant `onRegenerateDisplay` sont envoyés au
  `updateContext` suivant, avant les dessins de la frame : la règle de gale (aucun envoi après qu'un dessin l'a lue) tient. Un glyphe
  ajouté pendant le dessin attend la frame suivante, **comme aujourd'hui**.
- Quand l'atlas double de hauteur (`ResourceTexturedFont:368`), sa texture est refaite : les sets qui la lient sont refaits (version
  de la ressource vérifiée à chaque dessin), l'ancienne part par `destroyLater`. Sous Vulkan, un set gardé sur l'ancienne serait une
  erreur de validation : test sur le périphérique nul.
- Le choix du canal (style) reste dans `text.vert` ; mêmes coordonnées de texture, même échantillonneur : 0 px attendu.
- Les effets (`drawWithEffects`) restent plusieurs dessins, dans le même ordre ; le découpage du texte reste sur le CPU (quads coupés)
  ou dans le shader (`u_clip`, `discard`).
- `drawMatrix(modèle, profondeur)` (éditeurs) devient `drawMatrix(pass, P, V, modèle, profondeur)` : le texte dessiné dans la passe de
  la vue qui l'appelle (Q-R4-11).

### 2.6 Images et textures

`CompositingImage`, `CompositingTextured`, `CompositingSVG` et `CompositingIcons` dessinent par `ewol.image` : la `GpuTexture` de leur
ressource, son `samplerDesc()` (plus proche et répétition pour les images de thème, `ResourceThemeImage:114`), un set par
(texture, échantillonneur), refait quand la ressource change de version. Le test de profondeur par drapeau de `CompositingImage`
(`:113-116`) et la sauvegarde du mélange (`wasBlending`) disparaissent : sans profondeur, mélange par pipeline.

### 2.7 Données de sommets

- **Tampons gardés** (recommandé, décision de conception) : chaque compositing a ses `GpuBuffer` `DYNAMIC` (positions, couleurs,
  coordonnées de texture), dans une petite ressource d'ewol (`UiVertices`) qui garde le moment d'aujourd'hui : `flush()` la confie au
  gestionnaire, l'envoi se fait au `updateContext`, une fois par frame au plus, avant les dessins (la règle des `DYNAMIC`). La plupart
  des widgets ne changent pas d'une frame à l'autre : rien n'est recopié. Le compteur caché d'ewol descend à 0
  (`ResourceVirtualArrayObject` n'y est plus) ; les listes du CPU (`outTriangles`, `outColors`) restent pour `SoftwareRaster`.
- **L'anneau de la frame** (`transientVertices`, que `RENDER_BACKENDS.md` évoquait) recopierait toute l'interface à chaque frame : à
  garder pour ce qui change à chaque frame si la mesure le demande (curseur, anneau de focus, inspecteur), pas en R4.2.
- Un compositing dessiné deux fois dans une frame (sous une pop-up, dans le voile puis dans la fenêtre) lit deux fois le même tampon :
  permis.

### 2.8 Le voile flou

La passe `ewol.backdrop` devient une cible empilée dans `UiFrame` : les widgets dessous y dessinent par l'API (plus par la façade).
Le test `FacadeMode.api() == OPENGL` part : le voile existe sous tous les backends. Sous Vulkan, le ticket de `readback` n'est prêt
qu'en fin de frame : `BackdropRenderer` le garde et floute à la frame suivante (une frame de voile uni, ou du flou précédent, à
l'ouverture ; rien ne change sous GL, où le ticket est prêt aussitôt). Après le temps de chauffe des captures, l'image est la même.

### 2.9 Pixels logiques et densité

ewol calcule déjà sa géométrie en pixels du framebuffer (l'échelle d'interface appliquée à la mise en page, `Widget.java:519`) et
`PixelRect` a la même origine en bas à gauche (le backend Vulkan retourne) : les rectangles de `UiFrame` passent tels quels. La
conversion points → pixels d'une fenêtre à haute densité est celle de gale (`SDL_S1.md` §2.8 ; densité 1 en S1), pas de R4.2. Les
rectangles des vues 3D sont en pixels du framebuffer (`RENDER_R4_GAME.md` §5) : une scène d'ewol à l'échelle 1,5 et un test sur le
périphérique nul (rectangles d'un widget 3D à l'échelle 2) le vérifient.

### 2.10 Présentation : AWT et GL, SDL et GL, SDL et Vulkan

ewol ne présente jamais : il dessine dans `frame.window()` et gale termine la frame.

| Fenêtre | `frame.window()` | Présentation |
|---|---|---|
| AWT + GL (éditeurs, jeu jusqu'à S1.7) | le framebuffer 0 du canevas (4 échantillons sur un écran, 1 sous Xvfb) | échange du canevas après la frame |
| SDL + GL (S1.4, jeu après S1.7) | le framebuffer 0 du contexte de SDL (`-Dgale.gl.samples`, alpha 0) | `GlPresenter`, `SDL_GL_SwapWindow` |
| SDL + Vulkan (R6) | l'image MSAA 4 à nous et sa profondeur | acquisition tardive, résolution dans la swapchain et présentation à `Frame.close()` |
| sans tête (`-Dgale.window=headless`) | l'image à nous | aucune : captures seulement (bancs, R4.2i) |

Le même code d'ewol tourne sur les quatre ; seul le nombre de segments a un coût différent (§2.1).

### 2.11 Ce que font ege, dementia et les éditeurs

- **ege** (R4.2g) : `Ege3DSceneWidget` prend son rectangle absolu et son découpage dans `UiFrame` (le défaut de §1.5 corrigé) ;
  `sceneView()` le donne à la vue ; `ViewPass` s'ouvre sur `frame.window()` et ce rectangle sous GL comme sous Vulkan (plus de
  `GlInterop.currentTarget`, d'`afterPass`, de `handToFacade`) ; `clearFacadeView` reste `@Deprecated` jusqu'à R4.2h. Le bloc de la
  façade d'`Ege3DSceneWidget` (projection, viewport absolu, profondeur) reste pour les sous-classes qui dessinent par la façade dans
  `onDrawScene` (les éditeurs), seulement là où la façade tourne, jusqu'à R4.6. Le `LabView` du kit (21) passe au même schéma que le
  widget.
- **dementia** (R4.2h) : `GameSceneWidget.onDraw` garde sa couture (`frame.draw`, HUD, `frame.drawInsets`) sans rien de la façade ;
  le rectangle et le découpage viennent de `UiFrame` (`ewolViewport()` et le `fogViewport` de `SceneFrame` deviennent le rectangle de
  la passe) ; `GlBridge`, la sauvegarde de l'état d'ewol dans `InsetRenderer` et `LabView` partent. Le test de profondeur que
  `GlBridge.renderEnvironment:87` allumait ne servait qu'aux replis hérités d'ege (lampes avant l'envoi de la palette, ciel sans
  programme natif) : en R4.2h il n'était plus allumé par personne (corrigé dans les corrections de R4.2h : c'est ege qui l'allume
  autour de chaque repli, `FacadeDepth`), et la capture de dementia compte les replis des premières frames.
- **éditeurs** (Q-R4-11) : AWT et GL. ewol y dessine par l'API comme dans le jeu ; leurs dessins de la façade (`onDrawScene`,
  `ResourceColored3DObject`, `WaterPlane`) restent dans la `ViewPass` sous GL, une restitution par vue et par frame ; `BillboardText3D`
  appelle le nouveau `drawMatrix(pass, …)` avec la passe de la vue (`ViewPass.current()`), seul changement d'eMapFactory en R4.2.

### 2.12 Ce qu'il reste de la façade après R4.2

| Dépôt | Avant | Après (estimé) | Ce qui reste |
|---|---|---|---|
| ewol | 132 / 0 / 141 | **10 / 0 / 3 / 0** (mesuré en R4.2f, inchangé en R4.2g : `OpenGL.` / `GlInterop.` / cachés / appels de dessin) | `FacadeHandOff` (8 `OpenGL.`, 2 cachés) et `CompositingText.drawMatrix(Matrix4f, boolean)` (2, 1 caché) : l'un donne la façade aux widgets qui le disent (`DrawsThroughFacade`), l'autre lit la projection et la caméra de la façade ; **jusqu'à R4.6** (les éditeurs), pas 0 avant |
| dementia | 43 / 0 / 20 | **0 / 0 / ≈ 0** | rien |
| ege | 61 / 2 / 73 | **34 / 1 / 71** (mesuré en R4.2g) | `Ege3DSceneWidget` (le bloc des éditeurs, 10), `ShadowMapResources` (10 + 1, lanceurs hérités), `EngineSkybox` (4), `TransformRender`, `EnginePostProcess`, `Environement` (2 chacun), `SceneView`, `ComponentRender` (1 chacun) |
| eMapRender, éditeurs | 3, 2, 2 | inchangés | R4.6 |

La façade reste dans gale, `@Deprecated`, pour ces seuls appelants, tous sous GL ; sous Vulkan elle lève (`FacadeMode`). Elle part
avec `GlInterop` à la fin de R4, après R4.6. Les restitutions par frame tombent à 0 dans le jeu ; dans un éditeur, une par vue 3D.

## 3. Sous Vulkan

### 3.1 Ce qu'il faut à ewol

Ses 4 programmes natifs, la passe en segments, aucun appel de la façade (R4.2f), le voile lu à la frame suivante, les envois avant les
dessins (déjà la règle), les pipelines faits au premier dessin (cache disque de gale). ewol tourne sous Vulkan **dès R4.2f**, sans
attendre ege ni dementia : ses images de référence sous Vulkan (lavapipe, sans tête) en sont la preuve (R4.2i, partie ewol).

### 3.2 L'alpha de la fenêtre

La fenêtre de GL n'a pas d'alpha (AWT sous Xvfb lit 255, SDL est fait avec alpha 0, `SDL_S1.md` S1.4) ; celle de Vulkan en a un, que
`captureWindow` garde (décision de `RENDER_VULKAN.md`, §5 étape 4). Avec `ALPHA` sur l'alpha, chaque dessin translucide d'ewol y
écrirait `a² + (1 − a)` : des milliers de pixels d'interface à un alpha sous 255 dans les captures, rien à l'écran (swapchain opaque).
Recommandation (Q-R4-17 (a)) : sur la fenêtre, alpha `ONE, ONE_MINUS_SRC_ALPHA` (`BlendState` sépare déjà les facteurs,
`BlendState.java:16-17`) : 0 px sous GL par construction (pas de bits d'alpha), alpha 255 sous Vulkan sur un fond opaque ; les cibles
hors écran (le voile) gardent `ALPHA`, à l'identique.

### 3.3 La première frame complète de dementia (ce qu'il faut à R6.10)

- R4.2 entier (ewol, ege, dementia) ; le banc 3D de R4.5f donne déjà la 3D sous Vulkan, ses tolérances sont la base.
- `reference-images.sh compare --backend vulkan` (R4.2i) : `-Dgale.backend=vulkan -Dgale.window=headless -Dgale.vk.device=cpu
  -Dgale.vk.windowSamples=1 -Dgale.vk.pipelineCache=off`, lavapipe seul, comme `scene-bench.sh` ; 9 scènes sur 9 (`night_fog_msaa` ignorée
  tant que lavapipe plantait ; contournement de `selectCascade` du 2026-12-08, `RENDER_R4_GAME.md` §9) ; tolérances par région écrites dans le script avec leur cause : celles du banc
  pour la 3D, plus les classes de l'interface (§4.3), mesurées (**fait en R4.2i**, §10 ; la partie jouée : `smoke-vulkan.sh`).
- C'est la moitié de R6.10 ; l'autre, la partie complète à l'écran, attend S1.7 (fenêtre SDL) et R6bis (Vulkan par défaut).

## 4. Filets de pixels

### 4.1 Ceux qui existent

Les 8 scènes de dementia à 0 px (compte exact), `smoke.sh --lab` et les 6 captures du labo d'armes, `ImageRenderTest`,
`author-render.sh`, les tests d'ewol (`SoftwareRaster`), `scene-check` et `scene-bench` (pour vérifier qu'ils ne bougent pas),
`render-api-check.sh` (la passe interruptible y gagne une cellule ou un test).

### 4.2 Ceux qu'il faut avant le code (R4.2a, Q-R4-16)

1. **Images de référence d'ewol** : `ewol/tools/ui-reference.sh` (`record`, `compare`, `selftest`, puis `--backend vulkan` en
   R4.2i), sur le modèle de `reference-images.sh` et `scene-check.sh` : Xvfb à soi (`-displayfd`), llvmpipe vérifié, 960 × 540, chaque
   scène dessinée deux fois et les deux égales, PNG commis, compte exact. Une application de test d'ewol (`UiReferenceApplication`,
   sources de test) monte une page du Showcase ou une scène à soi, **horloge figée** (`UiLoop.frame(Clock, long)` la prend déjà),
   animations et clignotement du curseur coupés, puis `captureWindow`. Scènes (≈ 16) : `buttons` et `form` en clair, sombre et
   médiéval (formes, dégradés, neuf-tranches, images du thème) ; `text` (styles dans les 4 canaux, balisage, ombre, contour, lueur,
   texte coupé) ; `images` (bandes transparentes, une texture RGB, SVG teinté, icônes) ; `lists` (défilement coupé à mi-ligne) ;
   `popovers` (la flèche) ; `dialogs` (pop-up sur voile flou) ; `motion` (surcouche figée à mi-animation : viewport flottant) ;
   `tooltip` et notification ; `inspector` ; `scale_150` (échelle d'interface 1,5) ; `glyph` (un glyphe hors de 0x20-0x7E : l'atlas
   qui grandit) ; `author` (les widgets d'auteur d'`AuthorWidgets`).
2. **Le cliquet de façade d'ewol** (`FacadeRatchetTest`, méthode de dementia) à **132 / 0 / 141**, qui descend à chaque sous-lot.
3. **Une scène `widget` dans `scene-check` d'ege** : un `Ege3DSceneWidget` au coin bas-gauche d'une fenêtre d'ewol, un panneau à
   droite, une étiquette par-dessus la 3D ; et, après R4.2g seulement, la même avec le widget ailleurs (le défaut corrigé, une image
   nouvelle, pas un écart).
4. **Une scène `pause` dans dementia** : le menu de pause sur la partie (une pop-up sur la 3D : le voile uni de `refused`, les
   segments).
5. **La sonde** (non commise, comme en R4.5) : l'état appliqué par dessin d'ewol, façade contre API (mélange et facteurs, culling,
   profondeur, viewport, scissor, dither), et les restitutions par frame.

### 4.3 Les classes de pixels attendues

- **Sous GL, 0 px** à chaque sous-lot. Classes possibles, à prouver par la sonde avant les images : *culling hérité* (des triangles
  en sens horaire dessinés après une texture RGB, que la façade coupait et que l'API dessine), *dither* (aucun sur llvmpipe attendu).
  Avec l'option (b) de Q-R4-12 seulement : *bords à un demi-pixel*.
- **Sous Vulkan** (R4.2i, tolérances) : *arêtes* (franges anti-crénelées des formes, 1 ou 2 pixels par arête, comme les arêtes du
  banc), *texte* (interpolation bilinéaire de l'atlas, 1 niveau), *mélange* (arrondi d'un niveau, comme l'arme du banc), *alpha de la
  fenêtre* (seulement si Q-R4-17 (b)), *3D* (les tolérances du banc).

## 5. Sous-lots

Chaque sous-lot fait un ou deux commits par dépôt, garde les builds verts, et laisse **sous GL** les images d'ewol, la scène `widget`
d'ege et les 9 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`) **sauf accord de l'utilisateur** (règle de Q-R4-6, reprise
par Q-R4-12). « Sonde » : §4.2, point 5.

| Lot | Dépôts, commits | Contenu | Prouvé par | En parallèle | Cliquets (estimés) |
|---|---|---|---|---|---|
| **R4.2a** filets | ewol 2 (outil et application ; images), ege 1, dementia 1 | §4.2 : `ui-reference.sh` et ses ≈ 16 images, `FacadeRatchetTest` d'ewol, scène `widget` d'ege, scène `pause` de dementia, sur le code d'avant | deux dessins égaux par scène, deux `compare` à 0 px ; `selftest` | tout (rien ne change) | ewol 132 / 0 / 141 posé |
| **R4.2b** contexte de dessin | gale 1 (passe interruptible, dither coupé une fois), ewol 1–2 (`UiFrame`, premier segment, portées, pont ; les 10 shaders morts supprimés dans un commit à part) | §2.1, §2.2, §2.3 ; les compositings dessinent encore par la façade, dans la passe de l'API | gale : tests sur le périphérique nul (interruption par `beginPass`, `blit`, `readback` ; passe non interruptible : exception), `render-api-check.sh` GL et Vulkan ; ewol : tests sur le périphérique nul (segments, scissor dans l'aire, viewport vide sauté) ; images d'ewol, `widget`, dementia 9 × 0 px ; sonde | — | ewol ≈ 125 |
| **R4.2c** formes | ewol 1 | `CompositingDrawing` sur `ewol.shape`, `color3Native`, `UiVertices` ; `color3` hérité supprimé | 0 px partout ; sonde (mélange, culling) ; tests (`SoftwareRaster` inchangé) | — (en série) | ≈ 117 / ≈ 128 |
| **R4.2d** images (fait 2026-12-07, §10) | ewol 1 | images, SVG, icônes, images du thème sur `ewol.image`, `textured3DNative`, sets par (texture, échantillonneur) ; `textured3D` supprimé | 0 px ; `ImageRenderTest` ; scène `images` (texture RGB : culling hérité) | — | ≈ 74 / ≈ 72 |
| **R4.2e** texte | ewol 1, eMapFactory 1 | `TextBase`, `CompositingText` sur `ewol.text` et `ewol.textEffect`, atlas qui grandit, `drawMatrix(pass, …)` et `ewol.text.depth` ; `BillboardText3D` ; `text`, `textEffect` hérités supprimés | 0 px (`text`, `glyph`, HUD de dementia) ; éditeur à l'exécution (étiquettes 3D) ; test de l'atlas sur le périphérique nul (sets refaits, `destroyLater`) | — | ≈ 45 / ≈ 10 |
| **R4.2f** fin de la façade dans ewol | ewol 1–2 | `Window`, `Widget`, `OverlayMotion`, `ScrollableWidget`, `Popover`, `WidgetInspector` sans façade, pont retiré ; voile par la cible empilée, sous tous les backends, ticket de la frame suivante ; alpha de la fenêtre (Q-R4-17) ; `GUIDE.md`, `ARCHITECTURE.md`, `PITFALLS.md` | 0 px ; images d'ewol aussi sous SDL + GL (0 px contre AWT) ; cliquet d'ewol, qui interdit tout nouvel appel | — | ewol **10 / 0 / 3 / 0** (le reste : `FacadeHandOff` et `drawMatrix`, jusqu'à R4.6 ; non pas 0 / 0 / 0) |
| **R4.2g** ege (fait 2026-12-07, §10) | ege 1–2 | §2.11 : rectangle absolu, `ViewPass` sur la fenêtre, `LabView` du kit ; bloc des éditeurs gardé | `widget` 0 px puis la scène du widget déplacé ; `scene-check` 0 px ; `ViewPassTest` et les tests d'ege ; labos d'eFlora et d'eArchi par `lab-smoke.sh` avant / après ; éditeurs à l'exécution ; dementia 9 × 0 px | R4.2i (ewol) | ege 61 / 2 / 73 → **34 / 1 / 71** |
| **R4.2h** dementia | dementia 1–2, ege 1 (`clearFacadeView` retiré) | §2.11 : `GameSceneWidget`, `InsetRenderer`, `LabView`, `GlBridge`, `fogViewport` | 9 × 0 px, aussi sous SDL + GL (`REF_WINDOW=sdl`) ; `smoke.sh --lab` ; labo d'armes ; sonde : **0 restitution et 0 appel de la façade par frame** ; suite de dementia | R4.2i (ewol) | dementia **0 / 0 / ≈ 0** |
| **R4.2i** Vulkan (fait 2026-12-08, §10) | ewol 1, dementia 1–2, gale doc | `ui-reference.sh --backend vulkan` et `reference-images.sh compare --backend vulkan` (§3.3), tolérances mesurées par région avec leur cause | 0 message de validation (synchronisation comprise), trois tirages égaux, deux exécutions égales ; GL inchangé | partie ewol dès R4.2f | — |

```
R4.2a ── R4.2b ── R4.2c ── R4.2d ── R4.2e ── R4.2f ──┬── R4.2g ── R4.2h ──┐
                                                     └── R4.2i (ewol) ─────┴── R4.2i (dementia) = moitié de R6.10
S1.7 : indépendant (avant, pendant ou après, Q-R4-13) ; R4.6 (éditeurs) après R4.2g ; fin de la façade après R4.6
```

- **En série** de R4.2b à R4.2f : chacun peut bouger des pixels de l'interface, un écart doit être attribué à un seul sous-lot. R4.2c,
  R4.2d et R4.2e peuvent se préparer en parallèle dans des clones, ils se posent l'un après l'autre, chacun mesuré sur la base du
  précédent. L'ablation (un compositing remis à la façade dans le scratch) range un écart.
- **R4.2g avant R4.2h** : dementia ouvre ses vues par `ViewPass` ; le passage de la passe sur la fenêtre et le rectangle doit précéder
  le retrait du pont de dementia.
- **Coordination** (comme `RENDER_R4_GAME.md` §5) : clones de scratch à `origin/develop` de chaque dépôt touché ou mesuré, jamais les
  copies partagées ; `git pull --rebase`, jamais de `push --force`, push avec le `core.sshcommand` du dépôt ; le `cp.txt` de dementia
  fait dans le clone, sur un dépôt Maven privé ; installation dans `~/.m2` seulement depuis l'arbre poussé, dans l'ordre du build (gale,
  ewol, ege, eMapRender, dementia, éditeurs), l'heure notée dans les faits ; la session de S1 (gale, dementia `--window`) touche
  d'autres fichiers, à rebaser juste avant de pousser.

## 6. Vérifications

- **Images** : `ui-reference.sh compare`, `scene-check.sh compare` (avec `widget`), `reference-images.sh compare`, compte exact, avant et
  après chaque commit de comportement ; un écart : l'image de différence, une classe par groupe de pixels (§4.3), l'ablation qui le
  prouve. Sous SDL + GL en R4.2f et R4.2h.
- **Tests sur le périphérique nul** (`NullDevice` compte passes, dessins, envois, destructions) : segments d'une frame d'ewol, passe
  interrompue et reprise, scissor dans l'aire, viewport vide sauté, pipelines par compositing, blocs aux décalages de la réflexion,
  sets refaits quand l'atlas grandit, rectangles d'un widget 3D à l'échelle 2. Ils exigent les sorties des shaders natifs.
- **Sonde** (non commise) : état par dessin, façade contre API ; restitutions et appels de la façade par frame.
- **Tests** : suite d'ewol (`lourd mvn test`, `GuideExamplesTest`, `ReferenceTest`, `ImageRenderTest` sous Xvfb), d'ege, de dementia,
  une fois chacune à la fin d'un sous-lot qui les touche.
- **À l'exécution** : labos du kit (`lab-smoke.sh`), labo de carte (`smoke.sh --lab`), éditeurs (sous Xvfb, captures avant / après).
- **Vulkan** (R4.2i) : lavapipe seul, validation avec synchronisation, comme `scene-bench.sh`.
- Lancés sous `lourd -c`, sorties dans des fichiers ; jamais une application hors de ses scripts (Xvfb à soi).

## 7. Risques

- **Parité des pixels sous GL.** (1) **Culling hérité** : `ResourceTexture2.bindForRendering` (`gale/…/ResourceTexture2.java:186-188`,
  et `ResourceTexture.java:131`) allume le culling pour une texture RGB ; la façade le laisse allumé jusqu'au `Window.sysDraw` suivant
  (`Window.java:1013`) : un dessin d'ewol en sens horaire après une image RGB est aujourd'hui caché, il serait dessiné par l'API. La
  sonde le dit avant les images (scène `images`) ; si c'est vu, l'écart est montré (Q-R4-12), pas imité. (2) **Dither** : coupé par
  ewol à chaque frame, ignoré par le backend GL de l'API ; gale le coupe une fois (R4.2b). (3) **Mélange** : `drawDepth` du texte prend
  la fonction laissée par le dessin d'avant : aujourd'hui toujours `blendFuncAuto` (`Window`, `ViewPass.afterPass`, `GameSceneWidget`
  la reposent), la sonde le vérifie. (4) **Viewport flottant** : troncature identique, sinon une classe « bords d'animation ».
  (5) **Shaders natifs** : `spirv-cross` peut réordonner une expression ; l'ablation hérité-par-l'API contre natif (dialecte hérité
  par l'API sous GL, `RENDER_API.md` §5.4) range un écart.
- **Imbrication.** Une passe étrangère qui s'ouvre pendant un dessin d'ewol ne peut pas arriver (les passes s'ouvrent entre deux
  dessins) ; un widget d'auteur qui garde l'encodeur de `UiFrame.pass()` au-delà de son dessin écrirait dans une passe finie :
  `PassRules` lève (passe fermée). Une vue 3D sous le voile : `refused`, comme aujourd'hui.
- **Performance.** Pendant R4.2c à R4.2e, les compositings encore à la façade alternent avec ceux de l'API dans la passe : une
  restitution par alternance (diff du suivi d'état, ≈ 1 µs), des centaines par frame, transitoires ; mesuré, pas optimisé. Après R4.2f :
  9 pipelines au plus, un bloc `Draw` par portée, aucun envoi pour une interface immobile. Sous Vulkan : segments MSAA (§2.1), pipelines au
  premier dessin (cache disque).
- **Auteurs de widgets.** Un widget qui dessine lui-même par la façade continue sous GL (dans la passe, une restitution) et lève sous
  Vulkan ; `GUIDE.md` dit d'utiliser les compositings ou `UiFrame.pass()`. ewolmaterialdesign n'appelle pas la façade.
- **Build.** ewol exigera `glslc` et `spirv-cross` (Q-R4-18) : un ewol sans ses programmes n'a plus d'interface du tout, pire qu'un ege
  sans 3D ; `init-maven-repo.sh` les exige déjà pour ege et dementia (il ne passe pas `-Dexec.skip`).
- **Équité et déterminisme** (`dementia/CLAUDE.md`) : le HUD reste au pixel (lisibilité inchangée) ; rien des paquets de simulation,
  d'IA ou de télémétrie n'est touché ; les captures restent déterministes et ne lisent pas l'horloge murale (horloge figée des images
  d'ewol).
- **Documentation d'ewol** : `CLAUDE.md` et `PITFALLS.md` décrivent le viewport posé « hors de `push` / `pop` » : réécrits en R4.2f.

## 8. Ce que R4.2 laisse

- **R4.6** (éditeurs) : leurs dessins de la façade (`onDrawScene`, `ResourceColored3DObject`, le fond de `BillboardText3D`,
  `ToolMapHeight`), `WaterPlane` ; le bloc des éditeurs d'`Ege3DSceneWidget`.
- **Restitution paresseuse de gale (R4.6)** : l'essai de R4.2h (omettre `restoreForFacade` à `GlRenderPass.java:557`
  et `GlFrame.java:146`, la restitution ne restant qu'à l'entrée de la façade) n'a été joué que sur **4 scènes du jeu** (`village_day`,
  `range`, `scope`, `pause`). R4.6 ne l'adopte qu'après l'avoir rejoué sur `scene-check.sh` d'ege (6 scènes + `widgetoff`) **et** une
  session d'éditeur (eMapFactory et ZeroK, la vue 3D et `onDrawScene`) : des appels bruts à GL, hors de la façade, supposent qu'une entrée de la façade a eu lieu avant eux, donc que gale a
  restitué son état (`ResourceProgram.java:190` et `:530` : `glBindBuffer` ; `OpenGL.unbindBuffer:1860` ; `OpenGL.texImage2D:2627`) : sans
  restitution à la fermeture de la passe, un appelant qui les enchaîne sans entrée de la façade avant eux lirait l'état du dessin de l'API.
- **Fin de R4** : les replis hérités d'ege (§2.12), puis la façade et `GlInterop` retirés de gale.
- **Plus tard, si la mesure le demande** : le modèle (b) d'imbrication (§2.1), l'anneau pour les sommets refaits à chaque frame (§2.7).

## 9. Questions

| # | Question | Options (recommandation d'abord) |
|---|---|---|
| Q-R4-11 | Les éditeurs restent en AWT et GL avec la façade jusqu'à R4.6. Que leur garde ewol ? | **(a) rien de la façade** : ewol dessine par l'API sous GL dans les éditeurs comme dans le jeu ; leurs dessins de la façade restent dans la `ViewPass` (une restitution par vue) ; `BillboardText3D` passe à `drawMatrix(pass, P, V, modèle, profondeur)` avec un pipeline à profondeur (un fichier d'eMapFactory, R4.2e) ; son fond reste à la façade jusqu'à R4.6. ewol finit à 0. (b) ewol garde le chemin de la façade de `drawMatrix` jusqu'à R4.6 : eMapFactory inchangé, ewol finit à ≈ 15 et garde `text` hérité. (c) les éditeurs sur un ewol figé jusqu'à R4.6 : deux arbres, non. |
| Q-R4-12 | Le rendu de l'interface, texte compris, peut-il changer au pixel en R4.2, et de combien ? | **(a) 0 px sous GL à chaque sous-lot** : modèle de découpage d'aujourd'hui (viewport par widget, plus un scissor), mêmes matrices dans le même ordre, même atlas, mêmes échantillonneurs ; un écart (culling hérité…) est mesuré, rangé, montré, et les références réenregistrées à part après accord (règle de Q-R4-6) ; sous Vulkan, des tolérances par région mesurées en R4.2i. (b) une projection de toute la fenêtre et le découpage par scissor seul (plus simple, une portée par frame), en acceptant une classe « bords à un demi-pixel » réenregistrée une fois. (c) une tolérance de quelques niveaux sur les bords du texte pour s'autoriser un autre filtrage : cache les régressions. |
| Q-R4-13 | R4.2 et S1.7 (la bascule du jeu sur SDL) : quel ordre ? | **(a) indépendants** : R4.2 ne dessine que dans `frame.window()` ; chaque sous-lot se prouve sous AWT + GL, R4.2f et R4.2h aussi sous SDL + GL (0 px contre AWT, prouvé possible en S1.4) ; S1.7 se fait après l'essai de l'utilisateur (S1.6), avant, pendant ou après R4.2. (b) S1.7 d'abord, R4.2 prouvé sur la fenêtre finale seulement : attend un essai manuel pour un lot qui n'en dépend pas. (c) R4.2 d'abord, S1.7 après : bloque S1 sans raison. |
| Q-R4-14 | Un repli de la façade dans ewol pendant la migration ? | **(a) aucun, famille par famille** : formes, images, texte passent l'un après l'autre ; une famille portée n'a plus de chemin de la façade, son shader hérité est supprimé dans le même commit ; les familles pas encore portées restent à la façade sous GL jusqu'à leur sous-lot ; l'ablation se fait dans le scratch. (b) un interrupteur global (`-Dewol.render=facade`) qui garde les deux chemins jusqu'à R4.2f : chaque compositing écrit deux fois, deux chemins à tenir égaux. (c) les programmes hérités par l'API sous GL comme étape intermédiaire commise : deux dispositions d'uniforms à écrire, à jeter ensuite. |
| Q-R4-15 | Comment les vues 3D s'imbriquent-elles dans la frame de la fenêtre ? | **(a) une passe de fenêtre en segments** (§2.1) : le premier efface, les suivants chargent, interrompue d'elle-même par toute passe ou copie étrangère (passe interruptible de gale), rouverte au dessin suivant d'ewol ; rien à changer dans `ViewPass` ni `SceneFrame` pour l'imbrication ; 3 segments par frame dans le jeu. (b) une phase de préparation (passes hors écran avant la passe de fenêtre, la 3D dans la passe d'ewol) : un seul segment, mais `SceneFrame` et les vignettes découpés ; plus tard si la bande passante MSAA le demande. (c) une passe par widget : des dizaines de passes, chacune avec son chargement sous Vulkan. |
| Q-R4-16 | Quels filets avant le code ? | **(a) R4.2a d'abord** : ≈ 16 images de référence d'ewol (`ui-reference.sh`, horloge figée, commises), scène `widget` d'ege, scène `pause` de dementia, cliquet de façade d'ewol, tous enregistrés sur le code d'avant, comme `scope` et `underwater` avant R4.5d. (b) des captures avant / après dans le scratch à chaque sous-lot : pas de filet durable, rien pour R4.2i. |
| Q-R4-17 | L'alpha de la fenêtre sous Vulkan : les dessins translucides d'ewol y écrivent un alpha sous 255, que les captures gardent. | **(a) sur la fenêtre, alpha `ONE, ONE_MINUS_SRC_ALPHA`** (couleur inchangée) : 0 px sous GL (pas de bits d'alpha), 255 sous Vulkan sur un fond opaque, les cibles hors écran gardent `ALPHA`. (b) garder `ALPHA` partout et tolérer l'alpha dans les comparaisons sous Vulkan : une classe de plus sur toute l'interface translucide. (c) `captureWindow` met 255 : défait la décision de `RENDER_VULKAN.md` (la capture dit ce que l'application a écrit). |
| Q-R4-18 | Les shaders natifs d'ewol : comment les construire ? | **(a) comme ege et dementia** : exécutions `shader-check` et `shader-build` du `pom` d'ewol, `glslc` et `spirv-cross` exigés, arrêt tôt avec le message de l'outil manquant ; l'exécution d'ewol ne suit pas `-Dexec.skip` (sans ses programmes, ewol n'a plus d'interface) — à vérifier dans le `pom`. (b) les sorties (SPIR-V, réflexion, GL) commises dans ewol et un test qui les compare aux sources quand les outils sont là : build sans outil, sorties à tenir à jour. (c) les sources héritées gardées comme repli sous GL quand les sorties manquent : un repli que Q-R4-9 a refusé pour dementia. |


**Décisions de l'utilisatrice (2026-12-07)** :

- **Q-R4-11 : ne pas toucher aux éditeurs, et les refaire dès que l'on est prêt.** eMapFactory et eMapFactoryZeroK ne changent pas pendant R4.2 (pas de `drawMatrix(pass, …)` pour `BillboardText3D`) : ewol garde le chemin de la façade dont les éditeurs ont besoin (`drawMatrix` et son texte hérité, ≈ 15 usages) jusqu'à R4.6 ; R4.6 suit R4.2 sans attendre et ramène ewol à 0.
- **Q-R4-12 : (c) une tolérance sur les bords du texte.** Partout ailleurs, 0 px sous GL à chaque sous-lot ; sur les seuls bords des glyphes, quelques niveaux sont admis pour permettre un autre filtrage. La tolérance est bornée et écrite (masque des bords du texte, nombre de niveaux, nombre de pixels mesurés) dans les filets de R4.2a, pour ne pas cacher une régression ; tout écart hors de ce masque reste montré et réenregistré seulement après accord.
- **Q-R4-13 : (a) indépendants.**
- **Q-R4-14 : (a) aucun repli, famille par famille.**
- **Q-R4-15 : (a) une passe de fenêtre en segments.**
- **Q-R4-16 : (a) R4.2a d'abord.**
- **Q-R4-17 : (a) alpha `ONE, ONE_MINUS_SRC_ALPHA` sur la fenêtre.**
- **Q-R4-18 : (a) comme ege et dementia.**

## 10. Faits

Chaque sous-lot écrit ici ses commits, ses mesures et ses écarts, comme `RENDER_R4_GAME.md` §9.

### R4.2a : les filets (2026-12-07)

Sur le code d'avant (develop : gale `5bc971b`, ewol `28611b1`, ege `2759667`, dementia `01a83ea7`), dans des clones de scratch, un dépôt
Maven privé, jamais dans `~/.m2`. Aucun fichier d'éditeur touché (Q-R4-11).

**Commits.**

| Dépôt | Commits |
|---|---|
| ewol | `e4e4637` `[TEST] Add the reference images tool of the interface` (`tools/ui-reference.sh`, `UiReferenceApplication`, `UiReferenceScenes`, `InspectorProbe`, `AuthorWidgetsGateway`, `CLAUDE.md`) ; `ae78363` `[TEST] Record the reference images of the interface` (17 images, 17 masques, `text-edges.txt`) ; `cbc6161` `[TEST] Add the facade ratchet of ewol at 132 / 0 / 141` |
| ege | `7c0e9f3` `[TEST] Add the widget scene to the scene check of ege` (`SceneCheckWidgetRun`, `scene-check.sh`, `widget.png`) |
| dementia | `dc66f2fd` `[TEST] Add the pause reference scene, recorded before R4.2` (`CaptureScene.PAUSE`, `GameLoop.chainCaptureFrame`, `pause.png`) |
| gale | ce texte |

**Images d'ewol** (`ewol/tools/ui-reference/*.png`, 960 × 540, llvmpipe, un Xvfb à soi par `-displayfd`, jamais `:99` ni `:101`, vérifié
par `ss -xlp` ; `DBUS_SESSION_BUS_ADDRESS` vers un socket absent, `XDG_RUNTIME_DIR` vide, pas de méthode de saisie, `NO_AT_BRIDGE`) :
`buttons_light`, `buttons_dark`, `buttons_medieval` (formes, dégradés, neuf-tranches du thème médiéval, interrupteurs, curseur, pastilles),
`form_light`, `form_dark`, `form_medieval` (champs, liste déroulante, boutons radio, case), `text` (les quatre styles en balisage, tailles, ombre,
contour, lueur, dégradé avec contour, lettres capitales, texte coupé par son défilement, ombre coupée au bord de la vue), `images` (photo RVB
avant les bandes transparentes, une texture sans alpha, SVG à deux tailles, icônes teintées), `lists` (liste et arbre coupés au milieu
d'une ligne), `popovers` (la bulle et sa flèche), `dialogs` (pop-up sur le voile flou, 8 px), `motion` (la boîte d'alerte arrêtée à
mi-ouverture : horloge de l'animation figée à `départ + 75 ms` sur 150 ms, viewport mis à l'échelle autour de son centre, demi-opacité),
`tooltip` (infobulle montrée par le focus du clavier, et une notification), `inspector` (le contour et le texte de l'inspecteur sur un
widget), `scale_150`, `glyph` (Latin-1, Latin étendu A, grec, cyrillique, en gras et en italique : 344 points de code hors de 0x20-0x7E (472 avec le gras et l'italique), l'atlas
grandit), `author` (les widgets d'`AuthorWidgets`). Les animations sont coupées partout sauf `motion` (horloge de `ThemeManager`
figée) ; aucun widget n'a le focus (pas de curseur qui clignote) ; l'horloge murale n'atteint aucune image. Chaque scène est dessinée
deux fois dans un même lancement (à trois frames d'écart) et les deux images doivent être égales ; `record` la fait en plus dans deux
lancements : quatre dessins égaux. **Deux `compare` à 0 px, 17 sur 17.** `inspector` écrit le fichier et la ligne de création du widget
visé (`InspectorProbe.java:15`) : déplacer cette ligne change l'image. Le fichier du Showcase n'est pas utilisé (projet à part) : les
scènes sont faites à la main.

**Tolérance sur les bords du texte (Q-R4-12 (c)), bornée et sur demande.** Par défaut, `ui-reference.sh compare` n'accepte **aucun pixel
différent** (R4.2b à R4.2d, et tout lot qui ne doit pas bouger un pixel de texte). `UI_TEXT_EDGES=1` (R4.2e seulement ; `UI_EDGE_LEVELS`
sans lui sort en erreur, 2) ouvre la tolérance, et elle est bornée :
- hors du masque : **0 px**, y compris l'intérieur des traits et le fond flou sous un voile ;
- le masque a deux parties (image de niveaux de gris `masks/SCÈNE.png`) : le **cœur** (255) = les pixels non dilatés où le rendu de
  l'atlas noir et blanc (`--atlas=binary`) diffère du rendu normal, donc la couverture partielle des bords ; l'**anneau** (85) = la
  dilatation de 1 px moins le cœur. Dans le cœur : au plus **6 niveaux** (`UI_EDGE_LEVELS`, 6 au plus) ; dans l'anneau : au plus **2** ;
  l'intérieur des glyphes (couverture pleine) reste à 0 ;
- par scène (`text-edges.txt`, colonnes `scène cœur anneau plafond plus2`) : au plus `plafond` pixels du masque différents (par défaut
  25 % du masque), au plus `plus2` pixels de plus de 2 niveaux (par défaut 10 %), et une **différence signée moyenne** sur le masque d'au
  plus 1 niveau (un changement de teinte systématique ne passe pas) ; les comptes du masque sont vérifiés à chaque `compare` ;
- les scènes à voile flou (`dialogs`, `motion`) font leur masque avec une fenêtre vide dessous (`--empty-backdrop`) : le fond flou
  n'entre pas dans le masque, il est tenu à 0 px ; `author` (sans texte) a un masque vide ; le chemin « sans masque » est supprimé ;
- `selftest` vérifie les comptes, la dilatation, le cœur et l'anneau, et la règle, sur des images synthétiques.
Le plafond d'avant (la taille du masque) ne se déclenchait jamais : bug corrigé. **Preuves, dans les deux sens** (changements
temporaires locaux dans `src/main`, jamais commis, `UI_TEXT_EDGES=1`, bornes de 25 %/10 %) : la couleur du texte à +4 niveaux
**échoue** sur les 5 scènes essayées (moyenne signée 1,15 à 1,37 pour 1 permis, anneau à 4 pour 2, trop de pixels) ; un filtrage
`NEAREST` de l'atlas échoue aussi aux bornes de 25 % (cœur jusqu'à 86 à 173 niveaux, 434 à 19 437 pixels), de sorte que les bornes
**ne sont pas calibrées sur ce changement** : un décalage des coordonnées de texture de 1/1000 de texel passe (jusqu'à 2 niveaux, moyenne
0,002, 0 px hors masque) et celui de 2/1000 échoue (au-delà des pixels permis, et des pixels hors masque à 1 niveau). R4.2e, qui change
le filtrage de l'atlas, mesurera l'écart réel de son changement puis écrira ses bornes par scène dans `text-edges.txt` ; sans accord,
rien d'autre que cette mesure n'élargit la tolérance. Sur le code d'avant, 0 px différent partout, dans le masque et hors de lui.

**Images ajoutées après la revue** (enregistrées sur le code d'avant R4.2b, ewol `cbc6161`, gale `a1d0a57` ; quatre dessins égaux chacune ;
24 scènes en tout) : `nested_scroll` (un défilement dans un défilement, coupe à l'intersection), `layers_main` et `layers_panel` (anneau de
focus du clavier et panneaux flottants de `Window.drawLayers`, dans le contenu et dans le panneau de devant), `drag_ghost` (le fantôme du
glisser-déposer, `OverlayMotion.drawFaded`), `zoom` (widgets de zoom différent de 1), `theme_images` (images de thème au texel le plus
proche et en mosaïque), `billboard_text` (le texte de `CompositingText.drawMatrix` sous une perspective avec une matrice de modèle de
panneau, comme `BillboardText3D` ; aucun éditeur touché, Q-R4-11).

**Déterminisme** : `LC_ALL=C.UTF-8`, `TZ=UTC`, `LANGUAGE`, `GDK_SCALE`, `GDK_DPI_SCALE`, `J2D_UISCALE`, `JAVA_TOOL_OPTIONS` et
voisins effacés ; `-Duser.language=en -Duser.country=US -Duser.timezone=UTC -Dsun.java2d.uiScale=1`, dossier utilisateur vide, `-Dewol.lang=en` ;
`sort -u` hors des locales ; `ss` obligatoire (échec franc sans lui) ; `-Xmx512m` ajouté à `MAVEN_OPTS` s'il n'en a pas ; l'atlas binaire est
dessiné deux fois et les deux sont égaux. Même bloc dans `scene-check.sh` d'ege (scène `widget` : `-Duser.home`, `-Dewol.lang`) et dans
`reference-images.sh` de dementia. Dementia : `pause.png` et `menu.png` affichaient la version de `pom.xml` ; en mode capture le jeu affiche
`GameVersion.CAPTURE` (0.1.0), les neuf images comparent à 0 px sans en enregistrer une seule de nouveau.

**Cliquet de façade d'ewol** (`FacadeRatchetTest`, méthode de dementia et d'ege) : **132 `OpenGL.` / 0 `GlInterop.` / 141 cachés**
mesurés par le test lui-même, égaux à §1.1. Un **quatrième compteur** compte les appels de tirage sur les ressources de gale que les trois
autres ne voient pas (`bindForRendering`, `unBindForRendering`, `renderArrays`, `getRendererId`, hors des imports) : **33**, plafond = compte exact
(mesuré aussi sur develop après R4.2b : toujours 33, avec 109 / 0 / 139 pour les trois premiers).

**Scène `widget` d'ege** (`scene-check.sh`, 5 scènes) : un `Ege3DSceneWidget` à 480 × 360 au coin bas-gauche d'une fenêtre d'ewol de
640 × 360, un panneau à droite (titre, deux textes, un bouton), l'étiquette « 3D view » par-dessus la vue (premier enfant d'un `Stack` =
dessus). L'environnement est celui de `materials` sans arbre ni lampe ; le widget n'appelle pas `env.periodicCall()` (les moteurs
avanceraient avec l'horloge murale). Deux images dans le lancement, égales ; l'image est celle de la fenêtre, en RVB. `--backend vulkan`
refuse la scène (exit 2) tant qu'ewol n'a pas de chemin Vulkan, et joue les quatre autres. **Les cinq scènes comparent à 0 px, deux
fois.** La scène du widget déplacé (après R4.2g) reste à faire. Le script isole aussi la session D-Bus et la méthode de saisie.

**Scène `pause` de dementia** (9 scènes) : le village à midi (`random:hamlet:1`, la pose de `village_day`) avec le menu de pause ouvert
à la frame 15 (`GameScene.openPauseForCapture`, par `GameLoop.chainCaptureFrame`), la photo à la frame 40 : un pop-up d'ewol sur la 3D.
**Neuf scènes à 0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`), deux fois** ; les huit images existantes ne sont pas touchées.

**La sonde** (non commise, comme en R4.5) : `scratchpad/probe/` de la session (`src/StateProbe.java`, `run.sh`, `out.log`). Des widgets
sondes, placés entre les widgets d'une fenêtre, lisent par `glGet` l'état de GL à leur dessin (mélange et facteurs, culling et sens de
face, profondeur et fonction, dither, scissor et sa boîte, viewport, programme) ; après R4.2b les mêmes lignes se liront sur l'API et se
compareront. Mesuré sur le code d'avant, sous llvmpipe : mélange `SRC_ALPHA, ONE_MINUS_SRC_ALPHA` sur la couleur et l'alpha, équation
`ADD`, pas de culling, y compris après une image RVB (le culling que la texture allume n'est donc pas visible aux dessins suivants :
à reprouver au sous-lot des images), pas de profondeur, pas de scissor, boîte de scissor = la fenêtre, viewport = le découpage du
widget, **dither allumé** à l'instant des dessins (malgré le « coupé à chaque frame » de `Window.sysDraw:1006` : la lecture se fait
dans un widget, avant tout dessin de la façade qui appliquerait le drapeau) ; la sonde ne compte pas encore les restitutions par
frame (il lui faudrait un crochet dans gale). Limite : une lecture entre deux widgets voit l'état appliqué, pas celui que la façade
tient en attente.

**Suites** (une fois, à la fin) : ewol 2 006 tests (0 échec, 1 ignoré), ege 337, dementia 3 540, tous verts.

**Reste.** La sonde des restitutions par frame ; la scène `widget` déplacée (R4.2g) ; les images sous Vulkan (R4.2i).

### R4.2b : le contexte de dessin d'ewol et la passe interruptible (2026-12-07)

Dans des clones de scratch de `origin/develop` (gale `a1d0a57`, ewol `cbc6161`, ege `7c0e9f3`, dementia `dc66f2fd`), un dépôt Maven privé, jamais
`~/.m2`. Aucun fichier d'éditeur, d'ege, de dementia ni de `ui-reference*` touché. Les compositings dessinent encore par la façade.

**Commits.**

| Dépôt | Commits |
|---|---|
| gale | `45505bb` `[FEAT]` la passe interruptible (code, tests, `API.md`, `RENDER_API.md`) ; `4707256` `[FEAT]` le dither coupé une fois à la création du périphérique GL |
| ewol | `d0de9e9` `[REFACTOR]` les dix fichiers de shaders morts supprimés ; `32985b1` `[FEAT]` `UiFrame`, le premier segment, les portées, le pont, le cliquet à 109 / 0 / 139 |

**La passe interruptible** (gale). `RenderPassDesc` porte un cinquième composant `Runnable onInterrupt` (`RenderPassDesc.java:17`, le
constructeur à quatre composants reste : une passe ordinaire est `onInterrupt == null`). `FrameRules.requireNoPassInterrupting`
(`FrameRules.java:89`) remplace `requireNoPass` dans `beginPass`, `copyBuffer`, `copyTexture`, `blit`, `generateMipmaps` et `readback` : si la
passe ouverte est interruptible, `PassRules.interrupt()` (`PassRules.java:251`) lance la fermeture du backend (`setCloser`, `:238` : le `close()` de
`GlRenderPass` qui résout, range et rend l'état à la façade, `GlRenderPass.java:100`, ou celui de `VkPass`, qui note `vkCmdEndRendering` et les
barrières, `VkPass.java:142` ; sans fermeture, le périphérique nul n'a que la règle), puis `end()`, puis rappelle l'interrupteur ; la règle
(« pas de passe dans une passe », « pas de copie dans une passe ») reste telle quelle pour toute autre passe, et une passe interruptible laissée
ouverte à `Frame.close()` reste un bug de l'appelant. Les groupes de débogage ne la suspendent pas. L'encodeur suspendu est fermé : un dessin
dessus lève « pass is closed », un `close()` de plus ne fait rien. Une passe que les règles refusent (aucun attachement) a déjà interrompu la
passe ouverte. Preuves : `InterruptiblePassTest` (périphérique nul, 5 tests : par `beginPass`, copie de tampon et de texture, blit, chaîne de mips,
readback ; passe ordinaire : exception ; passe laissée ouverte à la fin de la frame) ; `InterruptScenarios` (sources de test, le même code sur GL et sur
Vulkan) : la fenêtre en trois segments (le premier efface, interrompue par une passe étrangère puis par un readback, rouverte avec `LOAD`) et une
cible hors écran interrompue par une copie, un blit et un readback, comparées à un modèle à l'octet ; `gl-device-check.sh` (Xvfb, llvmpipe) et
`vk-device-check.sh` (lavapipe, 4 échantillons sur la fenêtre, 0 message de validation, synchronisation comprise, avec et sans débogage) les
passent ; `render-api-check.sh` GL et `--backend vulkan` inchangés (PASS, 0 px dehors la cellule 7).

**Le dither.** Constat qui corrige §7 (2) : la table de drapeaux de la façade part de « tout éteint » (`StateFlag.current = false`) ; le
`OpenGL.disable(flag_dither)` de `Window.sysDraw` demandait donc un état déjà « appliqué » et n'a **jamais** atteint OpenGL (la sonde de R4.2a lisait
bien le dither allumé). Gale le coupe maintenant une fois, au constructeur de `GlDevice` (`GlDevice.java:195`, `glDisable(GL_DITHER)` : valable pour AWT,
SDL et le contrôle de périphérique) ; `gl-device-check.sh` le lit (`glIsEnabled`). Sur llvmpipe (8 bits par canal) la sonde ne voit aucun écart :
toutes les images restent à 0 px. `API.md` ne dit plus que le dither n'est pas modélisé.

**`UiFrame`** (`ewol/src/main/org/atriasoft/ewol/render/UiFrame.java`). Faite par `Window.sysDraw` à partir de `Gale.getContext().getFrame()` (nulle sans
frame : rien n'est enregistré, le pont copie encore la portée), courante pendant le dessin (`UiFrame.current()`, fil de rendu), terminée dans un
`finally`. **Premier segment** : `UiFrame.clearWindow(fond)` à la place des trois appels de la façade (`clearColor`, `clear` couleur, `clear`
profondeur), après la mise à jour du voile (le voile dessine dans sa propre passe : aucun segment n'est ouvert avant l'effacement) ;
`CLEAR` couleur et profondeur 1 sur `frame.window()` (`STORE`, la profondeur seulement si la fenêtre en a une). **Segments suivants** :
paresseux, au premier changement de portée après une interruption (`LOAD`) ; `UiFrame.pass()` rouvre aussi pour un widget qui dessine par l'API ;
`suspend()` explicite. **Portée** : `UiFrame.viewport(...)` (flottants tronqués un à un, comme `OpenGL.setViewPort`), le scissor = viewport ∩ aire
(un rectangle vide hors de la fenêtre donne un scissor de taille 0), un viewport vide jamais posé sur la passe (gale le refuse ; la façade le reçoit,
et ne dessine rien comme avant), `push`, `projection`, `camera`, `pop` (la pop rend la projection d'avant et remet la caméra à l'identité, comme la pile
de la façade), `resetMatrices`. Posés par `Window` (viewport de la fenêtre), `Widget.drawInClip`, `OverlayMotion.setViewPort`, `ScrollableWidget`
(modes `CENTER` et `GAME`, le double dessin gardé), `Popover` (la flèche), `WidgetInspector`, avec les mêmes matrices calculées au même endroit.
**Le pont** : chaque appel de `UiFrame` refait l'appel de la façade (sauf sous Vulkan, `FacadeMode.isUsable()`), dans la passe ouverte (permis sous GL).
Écart avec §2.2 : à l'interruption, `UiFrame` redonne à la façade le viewport de la portée (la fermeture de la passe lui rend celui qu'elle avait à
l'ouverture, que les dessins de la portée avaient déjà remplacé) : ce que faisait la façade seule à travers la passe d'ege. Les drapeaux (dither
exclu), le mélange et `setBasicMatrix` de `Window` sont inchangés : ils partent avec R4.2f. Tests : `UiFrameTest` (11, périphérique nul, `FacadeMode` sur
`NONE`) : premier segment, interruption par passe, readback et copie, reprise avec scissor dans l'aire, viewport vide sauté, troncature, matrices,
frame sans périphérique, `pass()` avant l'effacement, frame laissée ouverte.

**Segments mesurés** (compteurs à `UiFrame.end()`, non commis) : `menu` 1 ; `village_day` et `pause` 2 (une interruption : les passes de la scène) ; `range` 2
(le §2.1 en annonçait 3 ; la raison n'est pas celle écrite ici d'abord : le HUD et les repères des vignettes ne sont dans aucun segment, voir « R4.2b corrections »)
; toutes les images d'ewol 1.

**Filets** (sous GL, clones à `origin/develop`, gale installé dans le dépôt privé avant les mesures) :
- ewol `ui-reference.sh compare` avec `UI_EDGE_LEVELS=0` : **17 images à 0 px**, masque compris ; les segments sont bien empruntés (26 frames de `dialogs`, 1
  segment chacune).
- ege `scene-check.sh compare` : **5 scènes à 0 px** (dont `widget`) ; `--backend vulkan` (lavapipe) : les 4 scènes 3D dans leurs bornes, 0 message de validation.
- dementia `reference-images.sh compare` avec `REF_FUZZ=0 REF_MAX_PIXELS=0` : **9 scènes à 0 px**.
- gale `render-api-check.sh` GL et `--backend vulkan` : PASS.
Rien n'est réenregistré.

**Cliquets.** ewol **132 / 0 / 141 → 109 / 0 / 139** (le §5 estimait ≈ 125) : les 21 appels de portée de `Widget`, `OverlayMotion`, `ScrollableWidget`, `Popover` et
`WidgetInspector` et 9 de `Window` (31 → 22) partent ; `UiFrame` en prend 7, le pont (`setViewPort` deux fois, `push`, `pop`, `setMatrix`,
`setCameraMatrix`, `setBasicMatrix`), qui partent avec R4.2f (132 − 21 − 9 + 7 = 109) ; le dither (1) aussi, hors de ce compte (corrigé : voir « R4.2b corrections »). ege et dementia inchangés (61 / 2 / 73 et 43 / 0 / 20).

**Restitutions par frame** (sonde `GlStateCache.handBackCount()` autour de `GameSceneWidget.onDraw`, non commise ; frames 10 à 39) : `village_day` **4**,
`night_fog` **5**, `range` **9**, inchangées : fermer un segment ne compte pas (aucune écriture de l'API entre l'ouverture et la fermeture que la façade ait à
se faire rendre).

**Reste.** `UiFrame` n'a pas encore de cible hors écran empilée (le voile, R4.2f) ; l'alpha de la fenêtre `ONE, ONE_MINUS_SRC_ALPHA` (R4.2c et suivants, avec
les pipelines) ; les images sous Vulkan (R4.2i).

### R4.2b corrections (2026-12-07, revue)

Dans des clones de scratch de `origin/develop` (gale `5d462d6`, ewol `94f718b`), un dépôt Maven privé ; ni `tools/ui-reference*` ni les images, ni un éditeur, ni
ege, ni dementia touchés.

| Dépôt | Commits |
|---|---|
| gale | `24d146d` `[FIX]` un envoi après une copie et un groupe de débogage terminent la passe interruptible ; `ead30a0` `[FIX]` la seconde exception gardée, aucune passe depuis la fonction de rappel ; `60aea76` `[TEST]` profondeur, résolution multi-échantillon, envoi, groupe, viewport de la façade (GL et Vulkan) ; `1435a6e` `[DOC]` `API.md`, `RENDER_API.md` ; `97dd3f2` `[DOC]` `SHADER_LINT.md` |
| ewol | `004c992` `[CLEAN]` l'import de `ScrollableWidget`, le plafond caché à 138 ; `30b7d17` `[FIX]` le scissor d'un segment au viewport vide, le viewport de la façade à l'ouverture d'un segment |

**1. Le HUD de dementia est dans aucun segment.** `GameSceneWidget.onDraw` (`:271-286`) dessine, après `frame.draw` (qui interrompt la passe de fenêtre), `hudRenderer.draw()`
puis, après `frame.drawInsets`, `insetHud.draw()` par la façade, sans segment ouvert : sous GL la façade dessine sans passe. C'est pourquoi `range` a **2** segments
(le premier avant la vue, le second ouvert par la portée du widget suivant) et non les 3 du §2.1. Le §10 de R4.2b le disait à tort (« le HUD et les repères tiennent dans le
même segment »). **Ce que fera R4.2c et suivants : rien de plus qu'appeler `UiFrame.current().pass()`.** Un compositing porté prend sa passe par
`UiFrame.pass()` ; `pass()` appelle `ensurePass()`, qui rouvre un segment `LOAD` (couleur et profondeur) avec le viewport et le scissor de la portée quand aucun n'est ouvert
(testé : `UiFrameTest`, `aForeignPassInterruptsTheWindowPassAndTheNextScopeReopensIt`). Le HUD rouvrira donc un segment, `frame.drawInsets` l'interrompra, les repères en
rouvriront un autre : **3 segments pour `range` après le port du texte et des formes du HUD, à mesurer en R4.2c puis R4.2e**. Aucune réouverture explicite n'est ajoutée à
dementia : elle n'aurait pour effet que de compter un segment de plus pour des dessins de la façade, sans changer un pixel, et `GameSceneWidget` est repris en R4.2h. Deux
points pour ces sous-lots : l'effacement de profondeur de la façade (`:273`) et le `setCameraMatrix(widgetCamera)` tombent avant la réouverture, donc avant le `LOAD`
(l'ordre est celui d'aujourd'hui) ; un compositing porté ne doit plus appeler `OpenGL.disable(flag_depthTest)` ni `OpenGL.enable(flag_blend)` autour : son pipeline porte son état.
Les compteurs mesurés (non commis) sont les mêmes qu'avant la correction : `menu` 1, `village_day`, `night_fog`, `night_fog_msaa`, `pause`, `range`, `range_impacts`, `scope`,
`underwater` 2 (une interruption), les images d'ewol 1.

**2. Un viewport vide laissait le viewport et le scissor du segment d'avant.** Gale refuse un viewport vide (`PassRules.setViewport`), donc `UiFrame` ne le posait pas, et le
scissor non plus : le segment dessinait dans la portée d'avant. Il pose maintenant le scissor vide de la portée (`intersect` donne un rectangle de taille 0) et garde le
viewport qu'il a ; aussi quand une portée vide rouvre le segment. Testé sur le périphérique nul (`UiFrame.passScissor()` et `passViewport()`, deux tests).

**3. Une réouverture par `pass()` laissait la façade au viewport de la fenêtre.** `openSegment` rend maintenant à la façade le viewport de la portée (comme `viewport()`,
et comme l'interruption : le même `facadeViewport()`). Testé (`UiFrameTest`, `theFacadeHasTheViewportOfTheScope…`, par la façade qui suit son état sous le périphérique nul)
et, sur le vrai GL, par `GlDeviceSmoke` : la fermeture d'un segment rend à la façade le viewport qu'il avait à l'ouverture (la raison du rappel à l'interruption), et
`OpenGL.setViewPort` reprend celui de la portée (viewport lu par `glGetIntegerv`, suivi du suivi d'état de la façade). Les restitutions par frame ne bougent pas
(sonde non commise, frames 10 à 39 : `village_day` 4, `night_fog` 5, `range` 9, comme avant).

**4. Ce qui lançait encore dans un segment ouvert.** (a) Un envoi (`upload`) qui suit une copie des mêmes octets ou texels : il s'enregistre entre les passes, comme la copie ; il
**termine** maintenant une passe interruptible ouverte (`UploadTracker.endPassForUpload`), et refuse toujours une autre passe, avec le nom de la passe à fermer. (b)
`pushDebugGroup` et `popDebugGroup` : **ils terminent** aussi la passe interruptible ouverte (`requireNoPassInterrupting`), ils refusent toujours une passe ordinaire. Décision
sur les groupes : ils restent hors des passes, parce qu'un groupe ouvert dans une passe qu'une interruption coupe serait coupé avec elle (l'étiquette de Vulkan entourerait
`vkCmdEndRendering`), alors qu'un groupe qui enveloppe les passes d'un propriétaire reste valable ; le segment d'ewol rouvert dans un groupe est terminé à la fin du groupe.
Aucun appelant d'ewol, d'ege ni de dementia ne pose de groupe aujourd'hui (seuls des tests). Vérifié sur GL et Vulkan (`InterruptScenarios.uploadsAndGroupsInterrupt`) : l'envoi
atterrit après la copie, qui garde l'ancien contenu.

**5. Couverture.** `InterruptScenarios` (GL et lavapipe, le même code) : une **profondeur** gardée sur trois segments, `STORE` puis `LOAD`, par des quads testés `LESS` à 0,5 / 0,75 /
0,6 (une profondeur qui ne revient pas recouvre la moitié gauche), sur une cible hors écran et dans la fenêtre (le coin 16 × 16 ; la fenêtre de Vulkan a 4 échantillons) ; une
cible **multi-échantillon** résolue dans `resolveTo` à chaque segment (l'API le permet : les échantillons sont rangés et rechargés, l'image résolue montre chaque fois ce que les
segments d'avant ont dessiné) ; l'envoi et le groupe ci-dessus.

**6. Exceptions et rappel** (`PassRules.interrupt`). Si la fermeture du backend lance, la passe est terminée et le propriétaire averti quand même ; si le rappel lance aussi, la
seconde exception est attachée à la première en `suppressed` ; une exception seule est lancée telle quelle. Pendant le rappel, `FrameRules.beginPass` lance (« called from the
interrupt callback ») : le rappel note, il ne rouvre pas ; la garde est levée après lui, exception comprise. Tests : `PassInterruptRulesTest` (5), `UploadTrackerTest` (4),
`InterruptiblePassTest` (8).

**Cliquets, arithmétique corrigée.** ewol `OpenGL.` : 132 → 109 = −21 (`Widget` 4, `OverlayMotion` 2, `ScrollableWidget` 6, `Popover` 4, `WidgetInspector` 5) −9 (`Window`
31 → 22) +7 (le pont de `UiFrame` : `setViewPort` compte deux fois, au `viewport` et au rappel d'interruption). Ni le dither ni « 5 appels de `Window` » ne figurent dans ce
compte. Cachés : 141 → 139 à R4.2b (−5 imports de `gale.backend3d` des cinq fichiers, +2 de `UiFrame`) → **138** : l'import de `OpenGL` de `ScrollableWidget` n'était plus utilisé
(`004c992`), le plafond est le compte exact. Les 33 appels de dessin et les 0 de `GlInterop` ne bougent pas.

**Filets, après les corrections** (GL sous Xvfb + llvmpipe ; Vulkan sous lavapipe seul) : ewol `ui-reference.sh compare` (`UI_EDGE_LEVELS` n'a d'effet qu'avec `UI_TEXT_EDGES=1` : la règle
par défaut est 0 pixel partout, masque compris) **24 images à 0 px** ; ege `scene-check.sh compare` **5 scènes à 0 px**, et `--backend vulkan` (4 scènes, 1 et 4 échantillons, débogage ou
non, 0 message de validation, dans les bornes d'avant) ; dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, **9 scènes à 0 px** ; gale `render-api-check.sh` GL et
`--backend vulkan` PASS ; `gl-device-check.sh` (38 PASS) et `vk-device-check.sh` (147 PASS, 0 message de validation, avec et sans débogage). Suites : gale 824 tests, ewol 2021, 0 échec ;
dementia non touché, sa suite n'est pas relancée. Rien n'est réenregistré.

**Lint des shaders.** `SHADER_LINT.md` : les dix fichiers supprimés d'ewol (le tableau en gardait 16 lignes) retirés, `textEffect` ajouté (8 lignes, plus aucune sans `#version`) ; les totaux et
les règles les plus fréquentes sont ajustés de la même différence à la main (les autres modules ne sont pas dans le scratch où l'outil a tourné : un `shader-lint.sh` complet les
régénérera).

### R4.2c : les formes par l'API de rendu (2026-12-07)

Dans des clones de scratch de `origin/develop` (gale `d9f7b4e`, ewol `30b7d17`, ege, eMapRender, eFlora, dementia `6eeb8efc`), un dépôt Maven privé, jamais `~/.m2` avant
la fin. Aucun éditeur touché (Q-R4-11), aucune image de référence réenregistrée.

| Dépôt | Commits |
|---|---|
| ewol | `01c8d4c` `[FEAT]` les formes d'ewol par l'API de rendu (code, tests, build des shaders, `tools/ui-shapes-check.sh`, `CLAUDE.md`) |
| gale | ce commit `[DOC]` (ce paragraphe, `SHADER_LINT.md` sans `color3`) ; gale n'est pas touché autrement |

**Ce qui dessine.** `CompositingDrawing` (et ses sous-classes : boîtes, dégradés, neuf-tranches, traits, fond de texte) ne passe plus par la façade : `draw()` appelle
`UiShapes.instance().draw(vertices, matrixApply, opacity)` (`CompositingDrawing.java:357`). `UiShapes` (`render/UiShapes.java:103`) prend la passe de `UiFrame.drawPass()`
(le segment de fenêtre rouvert avec `LOAD` si une interruption l'avait fini, ou la passe hors écran du voile), écrit le bloc Draw (projection en [0, 1] par `ClipSpace`,
vue = caméra de la portée : `:118-119`, inchangé tant que la portée ne bouge pas, donc une copie par frame dans l'anneau) et les constantes (transformation, opacité : `:120-121`).
- Programme natif `color3Native` : `src/resources/resources/ewol/data/color3Native.vert:8` (bloc Draw, set 2) et `:13` (constantes), `.frag` ; entrées `in_position`
  (location 0) et `in_colors` (location 3). Le `color3` hérité est supprimé dans le même commit (Q-R4-14) : pas de repli sur la façade pour les formes.
- Pipelines (`UiShapes.java:172-185`) : `ewol.shape` (fenêtre ; `WINDOW_BLEND` `:61`, `SRC_ALPHA, ONE_MINUS_SRC_ALPHA` sur la couleur et `ONE, ONE_MINUS_SRC_ALPHA` sur l'alpha,
  Q-R4-17), `ewol.shape.offscreen` (`ALPHA` : le voile flou garde son mélange d'avant). Triangles, pas de culling, pas de profondeur. Disposition : deux liaisons (`:64`),
  positions à 0 et couleurs à 3.
- Sommets : `UiVertices` (`resource/UiVertices.java`), tampons DYNAMIC de capacité puissance de deux, réécrits seulement après un `flush()` du compositing.
  `CompositingTextured` garde sa voie par la façade (son programme `textured3D` et son propre VAO) jusqu'à R4.2d.
- `UiFrame` : `begin(Frame, RenderDevice)` (`:101`), `drawPass()` (`:255`), `into(pass, aire, travail)` (`:284`, la passe hors écran du voile : `BackdropRenderer.java:132`,
  portée viewport/scissor restituée à la sortie), `clipProjection()` (`:459`, en cache). **Règle de portée** : les compositings ne lisent plus les matrices de la façade ; un widget
  qui pose les siennes (les widgets de scène des tests d'auteur, `Ege3DSceneWidget` en R4.2g) passe par `UiFrame.push/viewport/projection/camera/pop` (`AuthorWidgets.Scene` migré).
- Build des shaders (Q-R4-18) : `pom.xml:104` (`shader-check`, au `validate`) et `:130` (`shader-build`, au `compile`), comme ege et dementia ; `glslc` et `spirv-cross` requis, arrêt
  prématuré qui nomme l'outil manquant (vérifié avec `-Dgale.glslc=/nonexistent/glslc`) ; l'exécution d'ewol ignore `-Dexec.skip=true` (vérifié : les shaders sont faits quand même).

**Filets.** Sous GL, 0 pixel partout, sans rien réenregistrer : ewol `ui-reference.sh compare` **24 images à 0 px** (par défaut, strict ; `UI_TEXT_EDGES` non posé, Q-R4-12) ;
ege `scene-check.sh compare` **5 scènes à 0 px** ; dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, **9 scènes à 0 px** ; gale `render-api-check.sh` GL PASS. Le
`author` (widget de scène qui posait les matrices de la façade) était à 3200 px avant la migration de `AuthorWidgets.Scene` sur `UiFrame` ; il est à 0 après (le test était à
corriger, pas l'image). Dementia par SDL + GL (`REF_WINDOW=sdl`, strict) : **8 scènes sur 9 à 0 px** ; `pause` est à 15418 px (148 niveaux) **identiquement avant R4.2c**
(mesuré sur ewol `30b7d17`, mêmes 15418 px) : l'écart est celui de la fenêtre SDL sur cette scène, pas des formes ; à examiner avec S1, non attribué à R4.2c.

**Vulkan (sonde bon marché).** Une fenêtre d'ewol ne peut pas tourner sous Vulkan avant R4.2f (textes et images lèvent par la façade). `tools/ui-shapes-check.sh` (ewol,
`UiShapesRun`, une application de gale sans fenêtre d'ewol) dessine par `UiFrame` et `CompositingGC` des boîtes translucides arrondies, un cercle, un trait, une ellipse, dans
deux widgets, puis une passe d'un autre propriétaire interrompt la passe de fenêtre et un troisième widget la rouvre avec `LOAD` : trois frames, capture de la fenêtre. Résultats,
lavapipe seul, sans X : validation couche + synchronisation **0 message** (1 et 4 échantillons) ; débogage ou non, **0 px** d'écart ; alpha de la fenêtre **255 partout** (Q-R4-17) ;
Vulkan à 1 échantillon contre GL (llvmpipe) **0 px, 0 niveau** ; 4 échantillons contre 1 : 366 px, 12 niveaux au plus (bornes 500 / 20). GL : deux exécutions à 0 px.

**Cliquets (`FacadeRatchetTest`).** ewol `OpenGL.` 109 → **101**, `GlInterop` 0, cachés 138 → **128**, appels de dessin 33 → **30** (comptes exacts, les plafonds sont ces comptes).
ege et dementia inchangés (`FacadeRatchetTest` d'ege et de dementia non touchés).

**Segments et restitutions par frame** (sonde non commise, frames de régime). Avant R4.2c : `village_day` 2 segments / 4 restitutions, `night_fog` 2 / 5, `range` 2 / 9, `menu` 1 / 0,
`pause` 2 / 4. Après : `village_day` 2 / 5, `night_fog` 2 / 6, **`range` 3 / 11**, `menu` 1 / 8, `pause` 2 / 13. **`range` mesure bien 3 segments** (le HUD, dessiné par des formes,
rouvre un segment après `frame.draw`, `drawInsets` l'interrompt, les repères en rouvrent un autre : prévu au §10 R4.2b-corrections). Les restitutions montent parce que les formes
écrivent maintenant l'état par l'API alors que les textes et les images passent encore par la façade : chaque alternance forme (API) puis texte (façade) en coûte une. Provisoire, ces
restitutions tombent à 0 avec R4.2d et R4.2e, quand plus rien ne les alterne.

**Suites.** ewol 2032 tests, 0 échec, 1 ignoré ; dementia 3541 tests, 0 échec (première exécution depuis `6eeb8efc`). gale n'est pas touché (doc seulement) : sa suite n'est pas relancée.
Nouveaux tests : `UiShapesTest` (9), `ClipSpaceTest` (2), `UiFrame`/`OwnedResourcesTest` adaptés.

**Installations.** ewol installé dans `~/.m2` avec `-DskipTests` depuis l'arbre égal à `origin/develop` (`01c8d4c`) ; gale non touché, pas réinstallé.

### R4.2d : les images par l'API de rendu, et les corrections de la revue de R4.2c (2026-12-07)

Dans des clones de scratch de `origin/develop` (gale `91402a0`, ewol `01c8d4c`, ege, dementia), un dépôt Maven privé, jamais `~/.m2` avant la fin. Aucun éditeur touché (Q-R4-11),
aucune image de référence réenregistrée, aucun filet n'a bougé d'un pixel.

| Dépôt | Commits |
|---|---|
| gale | `ac64a5f` `[FEAT]` `CommandEncoder.openPass()` (la passe ouverte, quel qu'en soit le propriétaire) ; ce commit `[DOC]` (ce paragraphe, `SHADER_LINT.md` sans `textured3D`) |
| ewol | `21dc479` `[FIX]` un flux de sommets reste marqué changé jusqu'à ce que son envoi réussisse ; `fde67f2` `[FIX]` le fond d'un texte de billboard dans la passe de la vue 3D ouverte ; `2dc8905` `[FIX]` avertir quand un widget pose les matrices de la façade et dessine des formes ; `a3a264f` `[TEST]` le contrôle des formes régénère le voile à la deuxième frame et dessine hors écran ; `e767e5f` `[FEAT]` les images d'ewol par l'API de rendu |
| manifest | `c9913d4` `[DOC]` ewol a besoin de `glslc` et `spirv-cross` et ignore `-Dexec.skip` (`README.md:36`, `CLAUDE.md:108`) |

**Ce qui dessine.** `CompositingImage`, `CompositingSVG`, `CompositingIcons` et `CompositingTextured` (image de remplissage et cadres neuf-tranches du thème) n'appellent plus la façade :
chacun passe `UiImages.instance().draw(sommets, texture, échantillonneur, matrice, opacité)` (`CompositingTextured.java:186`, `CompositingIcons.java:142`, `CompositingSVG.java:94`,
`CompositingImage.java:89`). `UiImages` (`render/UiImages.java`) écrit les mêmes blocs que `UiShapes` (Draw : projection en [0, 1] et caméra de la portée ; constantes : transformation, opacité).
- Programme natif `textured3DNative` (`src/resources/resources/ewol/data/textured3DNative.vert:8` bloc Draw set 2, `:13` constantes, `:18-20` entrées `in_position` 0, `in_textureCoords` 1,
  `in_colors` 3 ; la texture et son échantillonneur en set 1). `textured3D` hérité supprimé dans le même commit : pas de repli sur la façade.
- Pipelines (`UiImages.java:213-218`) : `ewol.image` (`WINDOW_BLEND`, celui des formes : `ONE, ONE_MINUS_SRC_ALPHA` sur l'alpha, Q-R4-17) et `ewol.image.offscreen` (`ALPHA`). Triangles, pas de
  culling, pas de profondeur. Disposition à trois liaisons (`:61`), flux de `UiVertices` : positions (fente 0), coordonnées de texture (1), couleurs (3).
- `UiTextureSets` (`render/UiTextureSets.java`) : un `ResourceSet` par (texture, échantillonneur), gardé (`CAPACITY` 256, le moins récemment utilisé part le premier), refait quand la texture est
  recréée. L'échantillonneur est le `samplerDesc()` de la ressource (`ResourceThemeImage.java:113` : plus proche voisin ou linéaire, bouclage), faute de quoi les pixels différeraient de la façade.
  Une texture pas encore envoyée (`getTexture()` nul) n'est pas dessinée ; la façade avertissait puis dessinait avec la texture liée avant (périmée).
- **Le culling d'héritage.** `ResourceTexture2.bindForRendering` ne peut activer le culling que si `dataColorSpace` n'est pas `rgba` ; or c'est `private final TextureColorMode dataColorSpace =
  TextureColorMode.rgba` (`ResourceTexture2.java:151`, lu `:180`) : constante, jamais autre pour `ResourceTexture2`, `ResourceTextureFile` et `ResourceThemeImage`. Le culling n'a donc jamais eu
  d'effet sur un pixel d'ewol (seul `ResourceTexture`, que ewol n'utilise pas, le pouvait). Les pipelines de l'API gardent `CullMode.NONE` ; rien à reproduire, 0 px tenu.
- Build : le `shader-build` d'ewol (`pom.xml:130`) fait `textured3DNative` comme `color3Native`.

**Corrections de la revue de R4.2c** (commits séparés, filets à 0 px) :
1. *Passe d'un autre propriétaire, non interruptible (la vue 3D d'ege).* `CompositingText.drawMatrix` dessinait son fond avec `UiFrame.drawPass()`, qui lève quand la passe ouverte n'est pas celle de la
   fenêtre. Règle : un dessin qui apporte ses matrices (`CompositingDrawing.draw(projection, caméra)`, `CompositingImage.draw(projection, caméra)`, `UiShapes.draw(..., projection, caméra)`,
   `UiImages.draw(..., projection, caméra)`) passe par `UiFrame.anyPass()` : la passe étrangère ouverte (gale `CommandEncoder.openPass()`, `NullFrame`/`GlFrame`/`VkFrame`) s'il y en a une, sinon la
   passe de dessin ; il y est compatible (même pipeline, même disposition) et les matrices lues sur la façade avant le fond sont celles de la vue, comme avant. Un dessin qui utilise la portée du widget
   pendant une passe étrangère est **sauté avec un seul avertissement** (une portée de widget n'est pas celle d'une vue 3D) au lieu de lever : `UiFrame.drawPass()` renvoie nul. `UiFrame.ensurePass()`
   ne rouvre pas la fenêtre par-dessus une passe étrangère. Tests sur le périphérique nul (`UiShapesTest`, `UiImagesTest`, `OwnedResourcesTest`, `InterruptiblePassTest` de gale).
2. *Matrices de la façade.* `UiFrame.checkFacadeMatrices()` (`UiFrame.java:306`) avertit une fois (sous le pont GL) quand `OpenGL.getMatrix()` ou `getCameraMatrix()` diffèrent de `projection()` et
   `camera()` de la portée au moment d'un dessin de formes ou d'images (le widget croit dessiner avec ses matrices, le dessin utilise celles de la portée). `ewol/doc/PITFALLS.md` corrigé (il disait
   encore que les compositings lisent la façade). `UiFrame.resetWarnings()` pour les tests (l'avertissement est unique pour le processus).
3. *Contrôle Vulkan.* `UiShapesRun` aplatissait chaque compositing une fois : à la deuxième frame il régénère maintenant le voile avec plus de sommets (réécriture d'un tampon DYNAMIC pendant que la
   frame d'avant est en vol, tampon plus grand refait) et dessine les formes (et l'image) dans une cible hors écran (`ewol.shape.offscreen`), pour que la validation de synchronisation de lavapipe les voie.
4. *`UiVertices`.* `changed[fente]` n'est remis à faux qu'après un envoi réussi (`UiVertices.java`, test qui force l'échec de l'envoi : le flux est renvoyé à la frame suivante).
5. *Manifest.* `README.md:36` et `CLAUDE.md:108` : ewol demande `glslc` et `spirv-cross` et ignore `-Dexec.skip=true`.

**Filets.** Sous GL, 0 pixel partout, sans rien réenregistrer : ewol `ui-reference.sh compare` **24 images à 0 px** (strict, `UI_TEXT_EDGES` non posé) ; ege `scene-check.sh compare` **5 scènes à 0 px** ;
dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, **9 scènes à 0 px** ; gale `render-api-check.sh` GL PASS.

**Vulkan (sonde bon marché).** `tools/ui-shapes-check.sh` dessine maintenant aussi les images : une image à bandes transparentes (linéaire), une tuile de quatre texels répétée et échantillonnée au plus
proche voisin (comme une image du thème), deux icônes, un SVG, plus une image dans la cible hors écran. Lavapipe seul, sans X : validation + synchronisation **0 message** (1 et 4 échantillons) ; débogage ou
non, **0 px** ; alpha de la fenêtre **255 partout** ; Vulkan à 1 échantillon contre GL (llvmpipe) **0 px, 0 niveau** ; 4 échantillons contre 1 : 402 px, 12 niveaux au plus (bornes 500 / 20). Une première
version de la sonde, avec la tuile à l'opacité 0,9, mesurait 76 px à 1 niveau (les deux rangées de bord de la tuile, `y` 156 et 195, `x` 276 à 313) : un arrondi de mélange de lavapipe contre llvmpipe sur
un coin translucide, cause non isolée plus loin ; la tuile est à l'opacité 1 dans la sonde commise, le mélange translucide est couvert par les boîtes des formes (même mélange), et le translucide texturé par le SVG (opacité 0,85) et les bandes de l'image (alpha de texel 0x50), qui passent à 0 px contre GL : la tuile à 0,9 tombait à 229,5, le milieu d'un arrondi (255 × 0,9), d'où les deux lavapipe et llvmpipe divergeaient d'un niveau, ce que ni 0,85 ni 0x50 n'atteignent.

**Cliquets (`FacadeRatchetTest`).** ewol `OpenGL.` 101 → **60**, `GlInterop` 0 → **0**, cachés 128 → **69**, appels de dessin 30 → **12** (comptes exacts, les plafonds sont ces comptes ; R4.2c avait 101 / 0 / 128 / 30 ;
la correction 2 a ajouté 2 appels : 103 / 0 / 128 / 30 entre les deux). ege et dementia inchangés.

**Segments et restitutions par frame** (sonde non commise, frames de régime ; les nombres de R4.2c sont identiques) : `village_day` 2 segments / 5 restitutions, `night_fog` 2 / 6, `range` 3 / 11, `menu` 1 / 8,
`pause` 2 / 13. **Les restitutions ne tombent pas à 0 avec R4.2d**, contrairement à ce que R4.2c prévoyait : le texte passe encore par la façade (R4.2e) et chaque alternance dessin API / texte façade en
coûte une ; les images ne changent le compte que si elles s'intercalent autrement, ce qu'elles ne font pas dans ces scènes. Elles ne sont pas tombées à zéro avec R4.2e non plus : voir R4.2e, le pont de `UiFrame` les garde jusqu'à R4.2f.

**Suites.** ewol 2049 tests, 0 échec, 1 ignoré ; dementia 3541 tests, 0 échec ; gale 828 tests, 0 échec, 1 ignoré (touché par `openPass()`, `InterruptiblePassTest`). Nouveaux : `UiImagesTest`, cas de passe étrangère de `UiShapesTest`, `UiVertices` (envoi qui échoue), avertissement des matrices.

**Installations.** gale et ewol installés dans `~/.m2` avec `clean install -DskipTests` depuis des arbres égaux à `origin/develop` après la poussée (ewol `e767e5f`) ; manifest poussé (`c9913d4`).

**Corrections : tests d'ege.** `openPass()` (gale `ac64a5f`) manquait aux deux encodeurs anonymes des tests d'ege (`RecordingFrame`, `TestEngineShadowPass`) : les tests ne compilaient plus. Ils délèguent maintenant à l'encodeur réel (ege `5733119`) ; suite ege complète sur gale et ewol de `develop` : 337 tests, 0 échec, 0 ignoré ; tests de dementia compilés sans erreur. Aucun autre encodeur dans eMapRender, eFlora, ewol, ni dans les éditeurs ; le proxy de `dementia` (`PassLog`) délègue `openPass` tel quel (la passe étrangère n'est pas journalisée).

### R4.2e : les textes par l'API de rendu, et les corrections de la revue de R4.2d (2026-12-07)

Dans des clones de scratch de `origin/develop` (gale `e0016c8`, ewol `e767e5f` puis les corrections, ege `5733119`, dementia, eMapRender, eFlora, les deux éditeurs), un dépôt Maven privé, jamais `~/.m2` avant la fin.
Aucun éditeur touché (Q-R4-11), aucune image de référence réenregistrée, **la tolérance `UI_TEXT_EDGES=1` (Q-R4-12 c) n'a pas servi** : tout est à 0 px, strict.

| Dépôt | Commits |
|---|---|
| ewol, revue de R4.2d | `bef2f4e` `[REFACTOR]` `CompositingImage.draw(projection, caméra)` supprimé ; `ee4d2bb` `[FIX]` `UiTextureSets` ne s'effondre plus au-delà de `CAPACITY` ; `2114b3a` `[FIX]` `UiFrame.pass()` lève au lieu de renvoyer nul ; `1778edf` `[FEAT]` `UiFrame.skippedDrawCount()` ; `d3140ec` `[DOC]` mélange d'une passe étrangère, règle du saut, plafonds du cliquet |
| ewol, R4.2e | `da1d890` `[FIX]` un flux de sommets identique n'est pas renvoyé ; `d8e65e3` `[FIX]` une police sans fenêtre d'ewol ne demande pas de redessin à un contexte absent ; `c188a2b` `[FEAT]` les textes par l'API ; `406900e` `[TEST]` textes, effets et étiquette en perspective dans le contrôle des formes |
| gale | `e0016c8` `[DOC]` qui rebranche et qui ferme dans la passe où un invité dessine (`CommandEncoder.openPass`) ; ce commit `[DOC]` (ce paragraphe, ligne de R4.2d, `SHADER_LINT.md` régénéré) |

**Ce qui dessine.** `CompositingText` (`drawDepth:158`, `drawMatrix:185/197`, `flush`) et `TextBase` n'ont plus de `ResourceProgram`, de VAO ni d'`OpenGL.` de dessin : `UiText.instance().draw/drawEffects(sommets, atlas,
échantillonneur, matrice, opacité)` (`CompositingText.java:169-213`). `UiText` (`render/UiText.java`, deux `Drawer`, `:210-211`) écrit les mêmes blocs que `UiShapes` et `UiImages` (Draw : projection en [0, 1] et caméra de la
portée ; constantes : transformation, opacité).
- Programmes natifs `textNative` et `textEffectNative` (`src/resources/resources/ewol/data/*Native.vert/.frag`, construits par le `shader-build` d'ewol) ; `text.*` et `textEffect.*` hérités supprimés dans le même commit : pas de
  repli sur la façade. Le canal de style est choisi dans le vertex comme avant (`mod(in_textureCoords, 1.0)` et la partie entière), mêmes coordonnées, même échantillonneur. Le fragment des effets échantillonne en `textureLod(…, 0)`
  (l'atlas n'a pas de mipmaps, même filtre, hors des dérivées des boucles) et sort par `terminateInvocation` (`GL_EXT_terminate_invocation`) : `spirv-cross` refuse `discard` en GLSL Vulkan (`demote_to_helper_invocation`).
- Pipelines (`UiText.java:173-176`) : `ewol.text`, `ewol.textEffect` (mélange de la fenêtre, `WINDOW_BLEND`, pas de profondeur), `…offscreen` (`ALPHA`), `…depth` (`DepthState.LESS_WRITE`, le seul `drawMatrix(.., true)` : `drawDepth` appelle `UiText.draw` sans profondeur, donc `ewol.text`, son drapeau ne touche que le fond) ;
  triangles, pas de culling, disposition de `UiImages` (positions 0, coordonnées de texture 1, couleurs 3 ; patern et place pour les effets).
- Atlas : un `ResourceSet` par (texture, échantillonneur) par `UiTextureSets` ; l'échantillonneur est le `samplerDesc()` de la police (linéaire, bouclage fixé). Quand l'atlas grandit (hauteur doublée) `ResourceTexture2` refait une
  texture : un autre jeu est fait au dessin suivant, l'ancien repart par `destroyLater` (`UiTextTest.theAtlasThatGrowsMakesAnotherTextureAndAnotherSetAndTheOldOnesGoBack`).
- **Éditeurs.** `drawMatrix(Matrix4f, boolean)` (eMapFactory, `BillboardText3D`) lit toujours la projection et la caméra posées par l'éditeur sur la façade (`CompositingText.java:186`, 2 `OpenGL.`, seuls restants dans ce fichier) et dessine
  dans la passe étrangère ouverte (`UiFrame.anyPass()`, pipeline `ewol.text.depth`) ; les éditeurs ne sont pas modifiés. `eMapFactory` et `eMapFactoryZeroK` compilent contre l'ewol de ce lot (`mvn compile`, rc 0) ;
  la scène `billboard_text` garde le chemin : 0 px.
- **Le tampon et son budget d'envoi** (découverte). Un widget qui reconstruit son texte à chaque frame (`billboard_text`) réécrivait le tampon de sommets à chaque frame ; gale n'autorise qu'un envoi d'un tampon DYNAMIC par
  frame et compte pour la suivante celui d'entre deux frames (`UploadTracker`) : « at most one upload per frame », scène non dessinée. `UiVertices` ne renvoie plus un flux dont les valeurs sont celles déjà envoyées
  (`UiVertices.java:203-227`, `Arrays.equals`, test `UiShapesTest.aCompositingFlushedAgainWithTheSameValuesIsNotUploadedAgainButOneThatChangedIs`).
- Les polices sans fenêtre d'ewol (`UiShapesRun`) : `addGlyph` appelait `Ewol.getContext().forceRedrawAllAsync()` sans contexte (NPE) ; gardé.

**Corrections de la revue de R4.2d** (commits séparés).
1. *`UiTextureSets` s'effondrait* au-delà de 256 paires dans une même frame (le moins récemment utilisé partait, donc chaque dessin ratait, faisait un jeu, en rendait un autre). Un tampon d'image
   (`UiFrame.frameNumber()`) : jamais une entrée de la frame courante ni de la précédente n'est évincée, la capacité est une borne molle revenue à `CAPACITY` à la frame suivante ; test à `CAPACITY + 1` paires en cycle (`UiTextureSetsTest`).
2. *`UiFrame.pass()`* : nul dans le code, la javadoc disait autre chose. Elle **lève** `IllegalStateException` quand une passe d'un autre propriétaire que rien n'interrompt est ouverte ; la javadoc le dit ; test.
3. *`CommandEncoder.openPass()`* (gale `e0016c8`) : la javadoc dit que le propriétaire rebranche pipeline, jeux et bloc Draw après un dessin d'invité et qu'un invité n'appelle jamais `close()`. Le mélange d'une passe étrangère ne peut
   pas se choisir sur sa cible (l'encodeur ne l'expose pas) : `WINDOW_BLEND` documenté dans `UiFrame.anyPass`. `openPass()` n'est pas devenu `default` (consigne).
4. *Compteur de sauts* : `UiFrame.skippedDrawCount()` compte les dessins à portée de widget sautés dans une passe étrangère (avertissement une fois pour le processus) ; lisible des tests et des sondes (`UiImagesTest`, `UiFrameTest`).
5. *Détails.* javadoc du plafond caché de `FacadeRatchetTest` : tous les fichiers comptés ; `ewol/doc/PITFALLS.md` : les images (R4.2d) et les textes (R4.2e) suivent la règle de la portée et le saut ;
   `CompositingImage.draw(projection, caméra)` supprimé (personne ne l'appelait, le test de passe étrangère passe par `UiImages`) ; la ligne de R4.2d cite le translucide texturé : le SVG (opacité 0,85) et les bandes
   (alpha de texel 0x50) tiennent 0 px contre GL, la tuile à 0,9 tombait sur 229,5 (255 × 0,9), le milieu d'un arrondi.

**Filets.** Sous GL : ewol `ui-reference.sh compare` **24 images à 0 px** (strict, `UI_TEXT_EDGES` non posé, `text`, `glyph` et `billboard_text` compris : le plan prévoyait une tolérance sur les bords du texte, elle n'a pas
servi) ; ege `scene-check.sh compare` **5 scènes à 0 px** ; dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, **9 scènes à 0 px**, et `REF_WINDOW=sdl` sur `menu` : 0 px ; gale `render-api-check.sh` PASS.

**Vulkan (sonde bon marché, lavapipe seul).** `UiShapesRun` dessine maintenant un texte (accents, grec, cyrillique : l'atlas grandit à la deuxième frame), un texte à ombres, flou et contour (les passes d'effets), le tout aussi dans la
cible hors écran, et une étiquette sous une perspective avec le test de profondeur (le chemin `drawMatrix` des éditeurs). Validation + synchronisation **0 message** (1 et 4 échantillons) ; débogage ou non, **0 px** ; alpha de
la fenêtre **255 partout** ; 1 échantillon contre GL : **0 px, 0 niveau hors de l'étiquette** ; 4 contre 1 hors de l'étiquette : 321 px, 12 niveaux (bornes 500 / 20). **L'étiquette en perspective** (boîte `120x100+200+0`)
diffère entre lavapipe et llvmpipe : 280 px, 68 niveaux au plus contre GL, 366 px et 51 niveaux entre 4 échantillons et 1 : **cause corrigée au lot R4.2f** : ce n'est ni une interpolation des coordonnées de texture ni une minification (l'étiquette est agrandie d'environ deux fois), c'est
l'auto-occultation par la profondeur aux jointures des glyphes (LESS avec écriture : le second quad d'un joint est refusé) ; sans profondeur la même étiquette ne diffère plus que de 2 niveaux (voir R4.2f) ;
bornes séparées dans `tools/ui-shapes-check.sh` (`VK_LABEL_PIXELS` 320 / `VK_LABEL_LEVELS` 75, 4 échantillons 420 / 60, resserrées en R4.2f), tout le reste restant à 0.

**Cliquets (`FacadeRatchetTest`).** ewol `OpenGL.` 60 → **33**, `GlInterop` 0 → **0**, cachés 69 → **5** (seulement des imports de `gale.backend3d`, quatre fichiers), appels de dessin 12 → **0** (comptes exacts) ;
`Compositing.applyOpacity`, devenue sans appelant, supprimée. Les 33 : `Window` 22 (les drapeaux et le mélange), `UiFrame` 9 (le pont), `CompositingText` 2 (les lectures de `drawMatrix`). ege et dementia inchangés.

**Segments et restitutions par frame** (même sonde que R4.2d, comptée à la fin de chaque frame d'ewol, frames de régime). Segments inchangés : `village_day` 2, `night_fog` 2, `range` 3, `menu` 1, `pause` 2.
Restitutions : `village_day` 5 → 5, `night_fog` 6 → 6, `range` 11 → 11, mais `menu` 8 → **17** et `pause` 13 → **22**. **Elles ne tombent pas à 0, elles montent là où l'interface est faite de texte** : une restitution est
comptée quand la façade parle après que l'API a écrit ; le pont de `UiFrame` (`OpenGL.setViewPort`, `push`, `setMatrix`, `setCameraMatrix`, `UiFrame.java:233,495,571-627`) et `Window` écrivent encore dans la façade à chaque
changement de portée, et chaque portée dessine maintenant par l'API (le texte comme le reste) : une alternance de plus par widget qui a du texte. Elles tombent avec le pont et les drapeaux de `Window` (lot R4.2f), pas avant.
Coût : quelques appels GL de remise par restitution (le contexte est partagé, rien d'autre ne bouge) ; aucun pixel.

**Suites.** ewol 2066 tests, 0 échec, 1 ignoré ; dementia 3541 tests, 0 échec ; gale non rejouée (javadoc seule depuis la dernière suite : 828 tests, 0 échec). Nouveaux : `UiTextTest` (11 : pipelines, jeux, passes d'effets,
atlas qui grandit, profondeur, passe étrangère, flux identique, rien sans frame), `UiTextureSetsTest` (3), `UiShapesTest` (flux identique), compteur de sauts et numéro de frame (`UiFrameTest`, `UiImagesTest`).

**Installations.** ewol installé dans `~/.m2` avec `clean install -DskipTests` depuis un arbre égal à `origin/develop` (`406900e`, le dernier commit poussé du lot R4.2e) ; gale non touché, pas réinstallé.

### R4.2f : le pont de `UiFrame`, les écritures de `Window` et le voile sans la façade (2026-12-07)

| Dépôt | Commits |
|---|---|
| ewol | `9a49aec` `[FEAT]` plus d'écriture de la façade par les fenêtres et les widgets d'ewol ; `5a20b37` `[FEAT]` le voile flou sur tous les backends, image d'une relecture tardive prise à une frame suivante ; `8bf8bd2` `[FIX]` ombre et contour sans couleur ; `8910b53` `[CLEAN]` des types à la place de `var` ; `cec3ffa` `[FIX]` un flux de sommets renvoyé à la mise à jour suivante ; `e801f72` `[TEST]` la profondeur de l'étiquette en perspective et les bornes resserrées ; `[DOC]` les docs d'ewol |
| gale | `74668ff` `[FIX]` rebrancher les jeux qu'un dessin d'une autre disposition de pipeline a dérangés (trouvé en jouant toute la fenêtre d'ewol sous Vulkan) ; ce commit `[DOC]` |

**Ce qui est retiré.** Le pont de `UiFrame` : plus d'`OpenGL.setViewPort`, `push`, `pop`, `setMatrix`, `setCameraMatrix` dans `viewport/push/pop/projection/camera/resetMatrices`, `openSegment` et `interrupted`, plus de `bridged()`,
`facadeViewport()` ni `checkFacadeMatrices()` (ni les appels de `UiText`, `UiShapes`, `UiImages`). `Window` n'écrit plus la façade (`Window.java:1005-1030` : plus de `disable` des 6 drapeaux, de `enable(blend)`, de `blendFuncAuto`,
plus de bloc de remise dans `drawLayers`). Le voile ne teste plus le mode de la façade (`BackdropRenderer.capture`, plus de `FacadeMode.api() != OPENGL`) : il dessine par l'API sur tous les backends.

**Ce qui reste pour les éditeurs et les vues 3D (R4.2g, R4.2h, R4.6).** (1) `widget/FacadeHandOff.java` (`wanted:55`, `give:83`, appelé par `Widget.drawInClip:3240`) : seul un widget dont le premier `onDraw` déclaré dans la
hiérarchie est hors de `org.atriasoft.ewol.` et `org.atriasoft.ewolmaterialdesign.` (les vues 3D d'ege et de dementia, les widgets des éditeurs) reçoit sur la façade son viewport, sa projection, sa caméra, le mélange allumé et la
profondeur coupée, avant son dessin ; un widget d'ewol ne la voit jamais. C'est ce dont ege (`Ege3DSceneWidget`, `LabView`) et dementia (`GameSceneWidget.ewolViewport()` lit `OpenGL.getViewport()`, `LabView` lit
`OpenGL.getCameraMatrix()`) ont encore besoin ; il reste jusqu'à R4.6 (R4.2g l'a gardé pour les éditeurs, et l'a rendu explicite : `DrawsThroughFacade`, voir R4.2g). 8 `OpenGL.`. (2) `CompositingText.drawMatrix(Matrix4f, boolean)` (`CompositingText.java:188`, marqué « jusqu'à R4.6 », Q-R4-11) lit la projection et la caméra de la
façade, comme `BillboardText3D` d'eMapFactory (`:77,104`) : 2 `OpenGL.`. Les éditeurs ne sont pas touchés (`ToolMapHeight` appelle encore `OpenGL.blendFuncAuto()`).

**Le voile sous Vulkan.** La capture rend un `ReadbackTicket` : prêt tout de suite sous GL, à la fin de la frame sous Vulkan. `BackdropRenderer.Gpu` garde le ticket et le flou demandé (`isPending()`, `poll()`), `Backdrop` note
`awaiting` et prend l'image tardive à la frame suivante (`takeLateImage`), pour la pop-up visée seulement (une pop-up fermée avant l'arrivée de l'image la jette). Le voile est uni jusque-là. Tests : `DialogBackdropTest`
(deux cas, l'image tardive et la pop-up fermée).

**Le défaut trouvé sous Vulkan (gale).** En jouant la fenêtre entière d'ewol sous Vulkan, la couche de validation a signalé `VUID-vkCmdDraw-None-08600` : un texte dessiné après une forme n'avait plus son jeu 1 (l'atlas).
`VkPass.applySets` ne reliait que les jeux au-dessus du plus bas changé ; un dessin de forme (jeu 1 vide) lie le jeu 2 avec une disposition dont le jeu 1 diffère, ce qui dérange le jeu 1 lié pour le texte, et le texte suivant le
croyait encore lié (même poignée). `VkPass.forgetDisturbed` oublie les jeux dont la disposition n'est plus compatible avec la liaison qui vient d'être faite (`VkPassSetsTest`, 2 cas). Sous GL rien ne bouge.

**Corrections de la revue de R4.2e.**
1. `CompositingText.effectPasses` passait une couleur nulle à l'ombre ou au contour d'un CSS sans couleur (`text-shadow: 0 0 2px`) : NPE à `UiText.java:363`. `colorOrText(color)` reprend la couleur du texte, comme l'ancien code
   (`UiTextTest.aShadowAndAnOutlineWithoutAColourTakeTheColourOfTheText`, les deux effets sans couleur).
2. (*Q-R4-20 est appliquée depuis R4.6f : `ewol.text.depth` est `LEQUAL` sans écriture, `ui-shapes-check.sh` a un occulteur ; voir `RENDER_R4_EDITORS.md` §6 et §7, « R4.6f ». Ce qui suit est l'état de R4.2e.*) La profondeur de `ewol.text.depth` **reste celle d'avant** : `LESS` avec écriture, le comportement GL des éditeurs, dont la référence est à 0 px. La différence de 68 niveaux de l'étiquette en perspective entre lavapipe et llvmpipe
   vient de l'auto-occultation par la profondeur aux jointures des glyphes (avec et sans profondeur, 14 px diffèrent sous Vulkan et 11 sous GL), et non d'une interpolation des coordonnées de texture ; l'étiquette est agrandie
   d'environ deux fois, pas minifiée (le §10 de R4.2e le disait faux). Mesures sous lavapipe contre GL : avec profondeur 280 px, 68 niveaux au plus (4 échantillons contre 1 : 366 px, 51) ; **sans profondeur** (`-Dui.shapes.labelDepth=false`,
   même exécution) 269 px, 2 niveaux (329 px, 12 niveaux). Bornes de `tools/ui-shapes-check.sh` resserrées entre les deux : 300 px / 70 niveaux (385 / 55 à 4 échantillons) ; une nouvelle vérification sous GL exige que la profondeur agisse
   sur l'étiquette (11 px, 38 niveaux sans elle, bornes 3 à 40 px et 20 niveaux au moins) et ne change rien hors de la boîte. **À R4.6** : considérer `LEQUAL` sans écriture pour `ewol.text.depth` ; avec des effets et la profondeur, la
   passe de l'ombre écrit la profondeur et le contour puis le texte, tracés après elle, échouent `LESS`.
3. `UiVertices` ne cache plus la cause d'ordonnancement : quand le tampon avait déjà un envoi (ou un dessin) dans la frame, le flux reste `changed`, `updateContext()` rend `false` (le gestionnaire redemande) et l'envoi se fait à la mise
   à jour suivante ; les dessins de la frame gardent ce que les tampons tiennent (`UiShapesTest.aBufferDrawnInTheFrameIsWrittenAtTheNextUpdate` et `anAnimatedCompositingFlushedTwiceInAFrameWithOtherValuesIsSentAtTheNextUpdate`).
4. Petites choses : la ligne « `drawDepth` utilise `…depth` » de R4.2e est corrigée (`drawDepth` n'appelle pas la profondeur, seul `drawMatrix(.., true)` le fait) ; « Installations : voir la fin du rapport » dit maintenant les faits ;
   `UiTextTest` n'a plus de `var`.

**Filets sous GL (tous à 0 px, rien de réenregistré).** ewol `ui-reference.sh compare` **24 scènes à 0 px** (strict) ; ege `scene-check.sh compare` **5 scènes à 0 px** ; dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`,
**9 scènes à 0 px**, et `REF_WINDOW=sdl` sur `menu` : 0 px ; gale `render-api-check.sh` PASS (46 vérifications) ; `vk-device-check.sh` PASS. eMapFactory et eMapFactoryZeroK compilent contre l'ewol de ce lot (`mvn compile`, rc 0) ; lancés
tels quels sous Xvfb (llvmpipe) pendant 25 s : la fenêtre et la vue 3D se dessinent. Un avertissement de BackdropRenderer revient environ toutes les 300 ms sous la pop-up d'accueil (« A widget under a pop-up threw… `beginPass: pass
'ewol.backdrop' is open` ») : la vue 3D d'ege ouvre sa passe dans la passe hors écran du voile, le voile reste uni ; **même code qu'à R4.2e** (la capture est redemandée à chaque changement), à régler avec la vue 3D (R4.2g).

**Vulkan, fenêtre d'ewol entière sous lavapipe** : `tools/ui-reference-vulkan.sh` (nouveau : les scènes de `UiReferenceApplication` jouées sans fenêtre sous `-Dgale.backend=vulkan -Dgale.window=headless -Dgale.debug=true`, validation et
synchronisation, 1 échantillon, lavapipe seul, jamais un GPU). **23 scènes sur 24** : **0 message de validation, alpha 255 partout**, et contre les références GL 12 scènes à 0 px, 8 à 9 px au plus (1 niveau : les bords du texte), et trois
à plus, avec leurs bornes par scène dans l'outil : `buttons_medieval` 138 px (19 niveaux), `drag_ghost` 126 px (5 niveaux), `theme_images` 256 px dont des traits d'un pixel à la jointure des textures à échantillonnage `NEAREST` (jusqu'à
168 niveaux ; la jointure tombe d'un texel autrement sur lavapipe). PASS partout. `billboard_text` n'est pas jouée : c'est la scène du chemin de la façade des éditeurs (`OpenGL.push`), refusée sous Vulkan par `FacadeMode` : voulu, jusqu'à R4.6.
`tools/ui-shapes-check.sh` reste la vérification des cas qu'une fenêtre ne voit pas (PASS partout : 0 message, alpha 255, 0 px hors de l'étiquette).

**Cliquets (`FacadeRatchetTest`).** ewol `OpenGL.` 33 → **10**, `GlInterop` **0**, cachés 5 → **3**, appels de dessin **0** (comptes exacts, non pas 0/0/0/0 : le reste est écrit plus haut : `FacadeHandOff` 8 `OpenGL.` et 2 cachés, `CompositingText` 2 `OpenGL.` et
1 caché). ege et dementia inchangés.

**Segments et restitutions par frame** (la sonde de R4.2e, comptée à la fin de chaque frame d'ewol, frames de régime). Segments inchangés : `village_day` 2, `night_fog` 2, `range` 3, `menu` 1, `pause` 2. Restitutions : `menu` 17 → **1**, `pause` 22 → **6**
(le pont et les écritures de `Window` en étaient la cause, comme prévu), `village_day` 5 → 5, `night_fog` 6 → 6, `range` 11 → 11 (la vue 3D et le HUD de dementia écrivent la façade eux-mêmes : R4.2h). Baselines de départ : 4 / 5 / 9.

**Suites.** ewol 2074 tests, 0 échec, 1 ignoré ; dementia 3541 tests, 0 échec ; ege 337 tests, 0 échec ; gale 830 tests, 0 échec (touché : `VkPass`). Nouveaux dans ewol : `FacadeHandOffTest` (4), `UiFrameTest.theScopeNeverWritesTheFacade`, deux cas du voile tardif, deux de `UiShapesTest`, un de `UiTextTest` ; dans gale : deux de `VkPassSetsTest`.

**Installations.** gale et ewol installés dans `~/.m2` avec `clean install -DskipTests` depuis des arbres égaux à `origin/develop` après la poussée (gale `74668ff`, ewol `26a0f35`) ; les dépôts des éditeurs ne sont pas touchés.

### R4.2g : la vue 3D d'ege dans la frame d'ewol, le voile sous la 3D et les corrections de la revue de R4.2f (2026-12-07)

| Dépôt | Commits |
|---|---|
| gale | `128b33f` `[FEAT]` Refuse the writes the rules of a frame forbid with a type of their own, FrameRuleException; `4ba46a3` `[TEST]` Check on lavapipe, validation on, that a textured draw, a draw of another layout and the textured draw again keep their set 1 ; ce commit `[DOC]` |
| ewol | `d75372b` `[REFACTOR]` Catch gale's FrameRuleException when a vertex buffer is sent again, not the text of its message; `3648702` `[FIX]` Keep the image under a pop-up while a late capture of the backdrop is on its way; `c34e029` `[FIX]` Forget the readback of an earlier capture when a new one starts, and give up one that never comes; `777afbb` `[FIX]` Give the facade to the widgets that say they draw through it, not to those whose onDraw is outside ewol; `8e53430` `[FIX]` Keep the matrix stack of the frame balanced when the drawing of a widget throws; `25e8adb` `[FEAT]` Give the 3D views what they need from UiFrame: the rectangle of the widget, the target, an off-screen target a view may interrupt; `003bd8e` `[FIX]` Draw a 3D view under a pop-up into the backdrop's target instead of failing on its open pass; `73a9d32` `[TEST]` Bound the Vulkan reference images region by region; `a025a01` `[DOC]` Pitfalls of the 3D views under ewol's frame, and drawDepth does not test the depth |
| ege | `8ae9479` `[FIX]` Draw the 3D view at its absolute rectangle in the target of ewol's frame; `3dd9cac` `[TEST]` Add the widgetoff scene and compare the widget scenes on Vulkan; `45fb7d8` `[DOC]` Describe the 3D view in ewol's frame: absolute rectangle, clip, target, the widgetoff scene |
| dementia | `5b24cf52` `[REFACTOR]` Mark the game and lab views as drawing through the facade; `a7547ff9` `[DOC]` The views of the game no longer read or hand back the facade's state |

**Le défaut du rectangle.** `Ege3DSceneWidget` plaçait sa vue en `(0, 0, taille)` : juste au coin de la fenêtre, faux ailleurs. La scène `widgetoff` (la même vue de 480 x 360 dans une fenêtre de 640 x 400, un panneau de 160 à gauche, une barre de 40 dessous)
**ne pouvait pas être enregistrée sur l'ancien code** : il dessine la 3D au coin bas gauche de la fenêtre, par-dessus le panneau et la barre. Le filet est donc enregistré sur le code d'après, et son contrôle est exigeant : `scene-check.sh compare` exige que la vue de
`widgetoff`, découpée (480 x 360 à 160 px du bord gauche), soit celle de `widget`, découpée, à `CROP_MAX_PIXELS` (150) près ; une vue mal placée diffère presque partout (≈ 150 000 px). Mesuré : 137 px sur 172 800 diffèrent (34 niveaux au plus), dispersés sur le sol, aucun sur les cubes ni
sur l'étiquette ; cause **probable, non établie** : le texel que llvmpipe choisit sur quelques fissures du sol quand ses tuiles se découpent ailleurs (aucun pixel de la vue ne bouge). `widget` reste à 0 px contre sa référence d'avant.

**Ce qui change.** `UiFrame` donne aux vues 3D : `widgetRect()` (le rectangle absolu du widget dessiné, posé par `Widget.drawInClip`, rendu à la sortie même en cas d'exception), `clipRect()`, `target()` (la fenêtre, ou la cible hors écran du voile) et
`into(Offscreen, …)`. `ViewPass` n'a plus de couture avec la façade : `FacadeSide`, `GlInterop.currentTarget`, `afterPass`, `handToFacade` et `isHandedToFacade` partent ; `ViewPass.openInUi(rect, clip[, couleur])` ouvre la passe au rectangle absolu, dans la cible d'ewol, avec le
découpage des parents pour scissor ; `begin()` ouvre la passe d'un coup (sous GL, pour que les dessins de la façade de `onDrawScene` des éditeurs y tombent, profondeur effacée). `Ege3DSceneWidget` et le `LabView` d'ege (21 appels de la façade) n'en lisent plus rien ; le bloc de la façade du widget
(projection, viewport absolu, test de profondeur) ne reste que là où la façade tourne, pour les éditeurs. **`DrawsThroughFacade`** (marqueur `@Deprecated`, jusqu'à R4.6) remplace l'heuristique du nom de classe de `FacadeHandOff` : `Ege3DSceneWidget`, `GameSceneWidget` et le
`LabView` de dementia l'implémentent (**le `LabView` d'ege non** : il dessine par l'API de rendu seule, sans la façade ; corrigé en R4.2g, corrections) ; les éditeurs, non touchés, l'ont par `ApplScene`.

**Le voile sous la 3D.** `BackdropRenderer` capture dans une passe hors écran interruptible (`ewol.backdrop`) qui porte une texture de profondeur (`ewol.backdrop.depth`, `DEPTH24`) réservée aux vues ; la vue y ouvre sa propre passe (couleur de la capture, cette profondeur), ce qui **interrompt** celle d'ewol,
qui se rouvre en `LOAD` ensuite : plus de « beginPass: pass 'ewol.backdrop' is open », le voile montre la vue 3D floue. Tests : `UiFrameTest` (interruption d'un segment hors écran et réouverture, la pile de matrices rendue après une exception, le rectangle du widget rendu), `ViewPassTest`
(`underAVeilTheViewDrawsIntoTheOffScreenTargetOfEwolNotTheWindow`, le rectangle absolu et le découpage), `BackdropRendererTest` (3), `DialogBackdropTest`. **Les éditeurs** (non touchés), compilés contre ce lot et lancés 25 s chacun sous un Xvfb à moi (llvmpipe) : la vue 3D se dessine sous la
pop-up d'accueil, **voilée et floue**, **0 occurrence de « is open »** (R4.2f : un avertissement toutes les 300 ms) ; captures d'écran lues pour eMapFactory et eMapFactoryZeroK.

**Corrections de la revue de R4.2f** (commits séparés). (1) `Backdrop` garde l'image courante pendant qu'une recapture est attendue (`fitBackdrop` au lieu de `setBackdrop(null)` : plus de clignotement sous Vulkan), `hasBackdrop()` reste vrai (test). (2) Un ticket que gale lâche ne laisse plus `pending` : `poll()`
abandonne après 16 relevés (`LATE_POLLS`) et rend la main (test). (3) `pending = null` en tête de `capture()` (test). (4) Le marqueur `DrawsThroughFacade` remplace l'heuristique et la réflexion de `FacadeHandOff` ; `ScrollableWidget` donne la façade à ses branches CENTER et GAME (test). (5) L'échec du voile est **collant par pop-up**
(`Backdrop.failed`, une `WeakReference`), la pile est écrite une fois puis une ligne, `Widget.drawInClip` et `ScrollableWidget` ont un `try/finally` qui rend la portée, `UiFrame.into()` équilibre la pile des projections (`WidgetDrawBalanceTest`, `UiFrameTest`, `DialogBackdropTest`). (6) `FrameRuleException` (gale, sous
`IllegalStateException`) est levée par `UploadTracker` pour les quatre refus des règles de la frame ; `UiVertices` l'attrape par son type, non par le texte (`UploadTrackerTest`). (7) `VkPassChecks.aSetDisturbedByAnotherLayoutIsBoundAgain` (texte, forme, texte sous lavapipe, validation active) : **sans `74668ff`** (l'appel de `forgetDisturbed`
retiré le temps d'un essai) la couche signale `VUID-vkCmdDrawIndexed-None-08600` et la vérification « 0 message » échoue ; avec, `vk-device-check.sh` PASS. (8) `tools/ui-reference-vulkan.sh` : bornes **par région**, `theme_images` à jointure masquée, le reste de chaque scène à **0 px, 0 niveau** : `buttons_medieval` 138 px, 19 niveaux : une ligne de pixels
(y = 240, x de 212 à 372 : 135 px) et 3 pixels isolés à 1 niveau ; `drag_ghost` 126 px, 5 niveaux : deux lignes (y = 183 et 214, x de 91 à 153) ; `theme_images` 256 px, 168 niveaux : des lignes et colonnes d'un pixel aux jointures des textures `NEAREST`. Pour les trois, mesuré : **des lignes ou des colonnes d'un pixel et rien d'autre**,
ce qui exclut un dessin perdu ou un widget déplacé ; la cause (un départage de texel que les deux pilotes tranchent autrement) est la plus probable, pas établie. (9) `PITFALLS.md` d'ewol : `drawDepth` ne teste pas `LESS` (`CompositingText.java:158`), seul `drawMatrix(.., true)` le fait ; §2.12 et §5 corrigés (le reste d'ewol est 10 / 0 / 3 / 0 jusqu'à R4.6, non 0 / 0 / 0).
**Images d'ewol sous SDL + GL : non faites** (`ui-reference.sh` n'a pas de `REF_WINDOW` ; seul `reference-images.sh` de dementia l'a) ; dementia sous SDL + GL : 9 scènes à 0 px (`REF_WINDOW=sdl`).

**Filets sous GL (tous à 0 px, rien de réenregistré hors `widgetoff`, nouveau).** ewol `ui-reference.sh compare` **24 scènes à 0 px** ; ege `scene-check.sh compare` **5 scènes à 0 px** (+ `widgetoff` : 0 px contre sa référence, et le contrôle du découpage) ; dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, **9 scènes à 0 px**, et sous SDL + GL aussi ;
gale `render-api-check.sh` PASS (GL et Vulkan), `vk-device-check.sh` PASS.

**Vulkan, lavapipe seule, validation et synchronisation actives.** `scene-check.sh compare --backend vulkan` joue maintenant `widget` et `widgetoff` (la fenêtre d'ewol entière, la 3D comprise) : **0 message de validation**, 1 échantillon contre la référence GL : `widget` 281 px (280 à 1 niveau, 1 à 2 et 3), `widgetoff` 307 px (dont 1 à 11 niveaux, une fissure du sol), tolérances 310 / 1 / 1 / 0 / 0 et 340 / 2 / 2 / 1 / 1 ; 4 échantillons contre 1 :
590 et 588 px, 87 niveaux ; avec et sans validation : même image au pixel. `ui-reference-vulkan.sh` : 23 scènes dans leurs bornes (ci-dessus), 0 message. (Le programme de la scène ne détruit pas le périphérique avant de rendre son verdict : les messages sont comptés jusqu'à la seconde image.)

**Cliquets.** ege `OpenGL.` 61 → **34**, `GlInterop.` 2 → **1** (les cartes d'ombre), cachés 73 → **71** (comptes exacts). ewol **10 / 0 / 3 / 0** et dementia inchangés (leurs cliquets passent tels quels).

**Restitutions par frame** (la sonde `GlStateCache.handBackCount`, non commise, sur le code d'avant et d'après, frames de régime). Scène `widget` d'ege : 19 restitutions sur 3 frames avant **et** après (≈ 6 par frame : la vue porte encore le bloc de la façade des éditeurs). ewol, 7 scènes (`nested_scroll`, `popovers`, `layers_main`, `inspector`, `dialogs`, `lists`, `form_light`) :
2 sur 3 frames (4 pour `dialogs`) avant et après. dementia (15 frames de régime) : `village_day` 5, `night_fog` 6, `underwater` 6, `scope` 11 par frame, avant **et** après, au pixel près de la mesure. Le marqueur ne change donc pas le compte **des scènes mesurées** (les widgets qui le portent le portaient par leur nom de classe) ; ce qu'il change est la certitude, non pas le coût. **Non mesuré** : les widgets qui perdent la restitution (le `LabView`, le `LabLabel` et le `LabSplitter` d'ege, qui n'implémentent pas le marqueur) ne paraissent que dans les labos d'eFlora et d'eArchi, qui n'ont pas été mesurés : pour eux le compte baisse, de combien reste à mesurer. Les
restitutions de dementia tombent à 0 avec R4.2h, non avant.

**Suites.** ege 331 tests, 0 échec ; ewol 2083 tests, 0 échec, 1 ignoré ; gale 831 tests, 0 échec, 1 ignoré ; dementia 3541 tests, 0 échec (chacune une fois, en arrière-plan, par `lourd`). Nouveaux : `ViewPassTest` (de 30 à **22** tests : 8 supprimés avec le code de la façade, `FacadeSide`, `handToFacade`, `afterPass`, `GlInterop.currentTarget` ; dont les deux de la cible d'ewol ; la suite d'ege est donc passée de **337 à 331**), `UiFrameTest` (+3), `BackdropRendererTest` (3), `DialogBackdropTest` (+2), `WidgetDrawBalanceTest`, `FacadeHandOffTest` (mis à jour), `UploadTrackerTest` (+1), `VkPassChecks` (+1).

**Installations.** gale, ewol, ege et dementia installés dans `~/.m2` avec `clean install -DskipTests` depuis des arbres égaux à `origin/develop` après la poussée (voir le rapport) ; les dépôts des éditeurs ne sont pas touchés.

### R4.2g, corrections de la revue (2026-12-08)

| Dépôt | Commits |
|---|---|
| ewol | `fd97e55` `[FIX]` Give a pop-up whose backdrop capture failed its chance again once it is closed; `bcfe2fd` `[FIX]` Give the 3D views the rectangle of the widget scaled with its pop-up, and draw a centered scrollable widget once; `6e3bbd9` `[DOC]` FacadeHandOff: the lab view of ege does not draw through the facade |
| ege | `d4f5611` `[TEST]` Bound the widgetoff crop to 150 pixels and 5 at 2 levels, and cap the open bucket of its Vulkan rest; `acc9bf5` `[TEST]` Test ViewPass.begin(), the editors' way to open the pass |
| gale | ce commit `[DOC]` |

1. **L'échec du voile n'est plus collant à vie.** `Backdrop.failed` est remis à zéro quand le pop-up est fermé (`dropClosed`) et quand plus aucun pop-up n'a de flou : un `Drawer` ou un `Dialog` réaffiché après une exception passagère retrouve son image floue (`DialogBackdropTest.aPopupWhoseCaptureFailedHasItsChanceAgainWhenItIsShownAgain`).
2. **La vue 3D suit l'animation du pop-up.** `Widget.drawInClip` posait `widgetRect` à l'origine et à la taille du widget, sans l'échelle d'`OverlayMotion` : une vue 3D dans un pop-up qui s'ouvre était dessinée à taille pleine. `OverlayMotion.moved` applique au rectangle la transformation que `setViewPort` applique au viewport (échelle autour du centre, glissement). `ScrollableWidget.systemDraw` pose aussi `widgetRect` dans ses branches CENTER et GAME (le rectangle de leur viewport, non mis à l'échelle comme lui), et **CENTER ne dessine plus deux fois** (le `if` de GAME est devenu un `else if` : CENTER tombait dans le `else` et appelait `super.systemDraw`, défaut d'avant R4.2g qui donnait deux fois la façade). Test avec une vue 3D de substitution : `WidgetRectTest` (le rectangle de chaque mode, un dessin par mode, l'échelle à 0,5). Filets GL à 0 px : aucun n'a bougé.
3. **Le contrôle de `widgetoff`** (`ege tools/scene-check.sh`) : la découpe de la vue doit différer de `widget` de **150 px au plus, dont 5 au plus à 2 niveaux ou plus** (mesuré : 137 px, **1** à 2 niveaux ou plus : 34 niveaux, une fissure du sol). Le seau « 11 niveaux et plus » du reste de `widgetoff` sous Vulkan était ouvert (`… 1 1` laissait passer un pixel à 255) : un sixième nombre optionnel, `N35`, plafonne les pixels à 35 niveaux ou plus (`340 2 2 1 1 0`). **Correction du texte de R4.2g** : l'unique pixel du seau de 11 niveaux est à **34 niveaux** (la même fissure), non à 11.
4. **`ewol.backdrop.depth` n'est pas allouée à la demande**, laissé tel quel : la cible hors écran porte la profondeur dans `UiFrame.Offscreen.viewDepth` avant de savoir si une vue va s'y dessiner ; la rendre paresseuse change `Offscreen`, `Target` et `ViewPass.openInUi` dans les deux modules, ce qui n'est pas simple. Le coût : une texture `DEPTH24` de la taille de la fenêtre pendant qu'un voile flou existe.
5. **Documentation.** Les comptes de tests (ci-dessus : `ViewPassTest` de 30 à 22, ege de 337 à 331) ; `ViewPass.begin()` testé (`ViewPassTest`, 2 tests) ; le `LabView` d'ege n'implémente **pas** `DrawsThroughFacade` (javadoc de `FacadeHandOff` et §10 corrigés) ; la phrase sur les restitutions par frame ne vaut que pour les scènes mesurées.

**Preuves** (arbres égaux à `origin/develop`, Maven privé). GL à 0 px : ewol `ui-reference.sh compare` 24 scènes ; ege `scene-check.sh compare` 6 scènes + le contrôle de la découpe de `widgetoff` (137 px, 1 à 2 niveaux ou plus, 34 niveaux) ; dementia `reference-images.sh compare` `REF_FUZZ=0 REF_MAX_PIXELS=0` 9 scènes. Vulkan (lavapipe seule) : ewol `ui-reference-vulkan.sh` 23 scènes dans leurs bornes ; ege `scene-check.sh compare --backend vulkan` 6 scènes, 0 message de validation, dans leurs bornes. Suites : ewol **2086** tests (2083 + 3), 0 échec, 1 ignoré ; ege **333** (331 + 2), 0 échec.

### R4.2h : dementia sans la façade (2026-12-08)

| Dépôt | Commits |
|---|---|
| ege | `f56b813` `[CLEAN]` Drop ViewPass.clearFacadeView, the views of dementia no longer clear through the facade ; `e9f094e` `[FIX]` Capture the state of the facade around the shadow maps only when something draws through it ; `71464fa` `[CLEAN]` Drop the import of the facade ViewPass kept after clearFacadeView ; `38c4def` `[FEAT]` Tell when a view opens on the window while ewol draws into the off-screen target of a veil |
| ewol | `4031ba0` `[DOC]` Dementia's views no longer draw through the facade: say that the hand-off is left to ege and the editors |
| dementia | `9e58e800` `[REFACTOR]` Draw the views of the game in the target of ewol's frame, without the facade |
| gale | `502d9b5` `[DOC]` ; ce commit `[DOC]` (les empreintes) |

**Ce qui remplace `GlBridge`.** Dans dementia, rien : la classe et son test (`GlBridgeTest`, 2 tests : le test de profondeur demandé à la façade) sont supprimés. **Mais le test de profondeur des replis d'ege était perdu** : voir les corrections de R4.2h, plus bas (ege `FacadeDepth`). `GameSceneWidget.onDraw` lit `UiFrame.current()` (`GameSceneWidget.java:270` : `widgetRect()`, `clipRect()`) et passe le rectangle absolu et le découpage à `SceneFrame.draw(current, taille, rect, clip)` ; la vue s'ouvre par `ViewPass.openInUi(fenêtre.viewport(), clip, horizon)` (`SceneFrame.java:364`), les incrustations de même (`InsetRenderer.java:321`, `Scene(…, window, clip)`), le brouillard par `FogRenderer.composite(cible, vue, clip, temps)` (`FogRenderer.java:247`, la surcharge publique de `:260` prend le périphérique, la frame et le `UiFrame`) et le laboratoire par `LabView.java:392`. La cible du brouillard est la cible hors écran de la scène, la vue se pose dans la cible d'ewol (la fenêtre ou la cible du voile). Le marqueur `DrawsThroughFacade` n'est plus porté par aucun widget de dementia ; `FacadeHandOff` ne sert plus qu'à ege et aux éditeurs (R4.6). Les règles du jeu (équité, déterminisme, durées) ne sont pas touchées : aucun test de règle ne change.

**Correction de la revue de R4.2g (le voile).** `SceneFrame`, `LabView`, `InsetRenderer` et `FogRenderer` ouvraient `ViewPass.open` sur la fenêtre : sous une pop-up floue cela termine le segment du voile. Ils passent tous par `openInUi`. `ViewPass.open` avertit (`warnIfUnderAVeil`, `ViewPass.java:288` ; **une fois par processus, corrigé : une fois par site d'appel**, voir les corrections) quand il s'ouvre sur la fenêtre alors qu'ewol dessine dans la cible hors écran d'un voile (test dans `ViewPassTest`) ; `FogRendererTest` ajoute le cas d'une vue sous un voile. `ViewPass.clearFacadeView` et son import d'`OpenGL` partent d'ege. `EngineShadow` ne capture plus l'état de la façade (`CallerState`) que si quelque chose dessine par elle (`ShadowDepthDrawer.ready`). **Raison corrigée** (voir les corrections) : la capture et sa restitution sont deux entrées de la façade, la restitution (`OpenGL.restoreState`) rendant l'état de gale à la façade **une fois par frame** ; elle n'est pas la source des ≈ 11 restitutions par frame, qui sont celles de gale à chaque fermeture de passe. Le commit `e9f094e` (« 11 hand-backs a frame ») disait le contraire : il en ôte une.

**Filets sous GL (tous à 0 px, rien de réenregistré).** dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0` : **9 scènes à 0 px**, et sous SDL + GL (`REF_WINDOW=sdl`) : 9 à 0 px ; `scene-bench.sh compare` (GL) : 5 scènes à 0 px ; ewol `ui-reference.sh compare` : 24 scènes à 0 px ; ege `scene-check.sh compare` : 6 scènes à 0 px, et le contrôle du découpage de `widgetoff` (137 px sur 150 permis, 34 niveaux, comme en R4.2g). `smoke.sh --lab` (Xvfb à moi, llvmpipe) : le laboratoire des bâtiments, avec et sans toit, et le laboratoire des armes, comparés à des captures du même scénario sur dementia d'avant (`a7547ff9`, jars de `~/.m2`) : la vue 3D est **la même au pixel**, seul le panneau d'information du bas diffère (430 x 132 px : la ligne « eFlora : » donne le chemin d'une copie de travail dans mes clones, pas « no working copy found ») ; le laboratoire des armes : 0 px.

**Vulkan, lavapipe seule, validation et synchronisation actives.** `scene-bench.sh compare --backend vulkan` : toutes les scènes dessinées dans leurs bornes, **0 message de validation**, `night_fog_msaa` SKIPPED (bogue de Mesa, comme avant). **Une frame complète de dementia, HUD et ewol compris, tourne sous Vulkan sans écran** : `village_day`, `range` et `pause` (le jeu entier, mode de débogage, 960 x 540, sortie 0, 0 message de validation ou de synchronisation). Écart contre la référence GL, mesuré au pixel (canal le plus différent, pas de tolérance) : `village_day` **95 px** sur 518 400 (83 niveaux au plus), `range` 651 px (59), `pause` 25 px (30), des pixels isolés et de petits segments (par exemple 20 px sur une ligne) ; pas de borne commise, R4.2i les fixe.

**Cliquets.** dementia `OpenGL.` 43 → **0**, `GlInterop.` 0, cachés 20 → **11** (les 11 restants : `ResourceVirtualArrayObject` dans `ObstacleRenderer` et `ObstacleShadowCaster`, l'import de `FrameCapture` dans `CaptureRun` : du code de ressource et de capture d'ewol et gale, non de la façade de dessin ; `GlBridge` n'y est plus). ege `OpenGL.` 34 → **28**, cachés 71 → **70**. ewol **10 / 0 / 3 / 0**, inchangé (`FacadeRatchetTest` et `FacadeHandOffTest` : 12 tests, PASS).

**Restitutions par frame : pas 0, et c'est gale qui les fait.** Sonde (`GlStateCache`, non commise), frames de régime : `village_day` 5, `night_fog` 6, `underwater` 6, `pause` 5, `range`, `range_impacts` et `scope` 11, `menu` 1 : les mêmes comptes qu'avant R4.2h. **Aucune ne vient d'une entrée de la façade** (0 restitution à une entrée ; la dernière frame de régime n'appelle la façade de dementia, d'ewol ni d'ege que pour des écritures de matrices d'`Environement.bridgeToFacade`, sans effet sur l'état de GL) : gale restitue **à chaque fermeture de passe** (`GlRenderPass.close`, `GlRenderPass.java:557`, puis `GlFrame.close`, `GlFrame.java:146`), 1 par frame pour la dernière fermeture, ≈ 11 pour les scènes à ≈ 11 passes. Essai non commis (gale modifié dans le classpath, `restoreForFacade` omis à ces deux endroits, la restitution ne restant que l'entrée de la façade) : `village_day`, `range`, `scope`, `pause` **restent à 0 px** et la restitution tombe à **0 par frame** de régime. **Atteindre 0 réclame donc un changement de gale** (restituer au prochain appel de la façade, non à chaque fermeture), pas de dementia ; il n'est pas fait ici (il touche tous les appelants de la façade, éditeurs compris : à décider avec R4.6). Question ouverte (le numéro Q-R4-12 est pris plus haut par la question des pixels : nommée ici *restitution paresseuse*) : le faire avant R4.6 ou avec lui ? **Réserve (corrections de R4.2h)** : l'essai n'a été joué que sur 4 scènes du jeu (`village_day`, `range`, `scope`, `pause`) ; avant que R4.6 l'adopte, il se rejoue sur `scene-check.sh` d'ege et une session d'éditeur (§8).

**Suites** (chacune une fois, en arrière-plan, par `lourd`). dementia **3540 tests**, 0 échec (3541 en R4.2g : −2 de `GlBridgeTest`, supprimé avec la classe qu'il testait, +1 le cas du voile de `FogRendererTest`) ; ege **334 tests**, 0 échec (331 de R4.2g, +2 de `begin()` de la revue de R4.2g, +1 l'avertissement du voile de `ViewPassTest`). ewol : seuls des commentaires et de la documentation changent (`FacadeRatchetTest` et `FacadeHandOffTest` : 12 PASS, la suite entière de 2083 n'est pas rejouée) ; gale : documentation seule (831 inchangé).

**Installations.** ege, ewol, dementia et gale installés dans `~/.m2` avec `clean install -DskipTests` depuis des arbres égaux à `origin/develop` après la poussée.

### R4.2h, corrections de la revue (2026-12-08)

| Dépôt | Commits |
|---|---|
| ege | `04fbf21` `[FIX]` Turn the depth test of the facade on around the fallback draws of the components and of the sky ; `aeafc71` `[TEST]` Test that EngineShadow captures the state of the facade only when a caster draws through it ; `e24a07c` `[FIX]` Tell once per call site that a view opens on the window under a veil ; `059b88c` `[DOC]` Say that the hand-backs of each pass are gale's, not the capture of EngineShadow's |
| dementia | `e4e090c8` `[TEST]` Probe the fallbacks of the facade in the first frames of a capture ; `82fe47a3` `[DOC]` The facade ratchet of dementia is 0 / 0 / 11, not 0 / 0 / 0 |
| gale | ce commit `[DOC]` |

1. **Le test de profondeur des replis d'ege était perdu (risque).** `GlBridge.renderEnvironment` allumait le test de profondeur de la façade avant `env.render` ; plus personne ne le faisait (dementia ne touche plus la façade, `FacadeHandOff` ne tourne pas pour lui, le défaut est éteint) alors que les replis d'ege existent encore : les sept `ComponentRender*` quand la palette ou le maillage n'est pas encore envoyé, et le ciel sans programme natif. Une lampe dessinée par la façade à la première frame après un chargement (ou un composant créé en cours de frame) aurait traversé les murs. **Réparé là où est le repli, dans ege** : `FacadeDepth` (`FacadeDepth.java:44`, `close():62`) allume le drapeau pour le dessin et rend à la façade l'état qu'elle avait ; `ComponentRender.drawThroughFacade` (`ComponentRender.java:173`) l'entoure pour les sept composants (un test lit les sources : aucun appel nu de `renderThroughFacade`) et `EngineSkybox.java:206` pour le ciel. Le drapeau n'est que noté (comme `Environement.bridgeToFacade`) : la façade l'applique avec le `updateAllFlags` du dessin ; **aucune entrée de la façade n'est faite quand aucun repli ne dessine** (pas de restitution de gale en plus : la sonde de §10 R4.2h reste valable). **Les éditeurs** : `Ege3DSceneWidget.onDraw` allume le test avant les passes, `FacadeDepth.on()` le trouve allumé et ne change rien (compte `turnedOn()` à 0 pour eux) ; vérifié aussi à l'exécution : eMapFactory et ZeroK, 25 s sous mon Xvfb (1920 x 1080, llvmpipe), la vue 3D du terrain est dessinée (vue floue sous la boîte de bienvenue : la vue 3D est dans la cible du voile), **0 px d'écart** contre les mêmes éditeurs sur les jars d'avant (`38c4def`), aucune erreur au journal. Cliquet d'ege : `OpenGL.` 28 → **32** (les 4 usages de `FacadeDepth` : `isEnabled` deux fois, `enable`, `disable`), caché 70 → **72** (ses deux imports) ; c'est une dette de plus jusqu'à R4.6, voulue : elle part avec les replis.
   - **Tests portés dans ege** : `FacadeDepthTest` (3 : un dessin de repli a le test allumé et la façade retrouve son état ; un appelant qui l'avait allumé, comme les éditeurs, le retrouve allumé, aucun compte `turnedOn` ; sous Vulkan la façade n'est pas appelée), `ComponentRenderFacadeTest.aFallbackDrawHasTheDepthTestOn` et `everyFallbackOfTheComponentsGoesThroughTheDepthTestedDoor`, `TestEngineSkyboxPass.theFacadeFallbackOfTheSkyIsDepthTested` (le ciel de repli, vu par `FacadeDepth.draws()` et `turnedOn()`).
   - **La sonde des premières frames** (`CaptureRun`, dementia) : à chaque frame d'une capture, elle note combien de dessins de repli d'ege ont été faits (`FacadeDepth.draws()`), et la capture **échoue** si un repli a été dessiné sans test de profondeur (`FacadeDepth.untested()` : le drapeau n'a pas pris). Elle compte depuis la première frame après le chargement de la scène (le `CaptureRun` naît à la mise en place de la scène, avant la première frame dessinée), le journal du jeu dit `facade fallback draws of ege per frame, from the first: [...]`. Mesure, les 9 scènes de `reference-images.sh` : **0 dessin de repli** dans les 40 premières frames de chaque scène (60 pour `menu`), 0 sans test de profondeur ; le chemin n'est donc pas pris dans le jeu aujourd'hui, et la réparation est une garde. **Pourquoi les références ne le voient pas** : l'image d'une capture est prise après la montée en température (40 frames), non aux premières : elles restent **à 0 px** (9 scènes, AWT et SDL) sans rien réenregistrer, et seule la sonde parle des premières frames ; elle ne couvre que les captures (non un chargement de partie à la main). `CaptureRunTest.theFallbacksOfTheFirstFramesAreCountedAndDepthTested` (la sonde compte 2, 0, 1 dessins sur trois frames, tous avec le test).
2. **`e9f094e` sans test, et une raison fausse (risque).** `TestEngineShadowPass` a maintenant les deux cas : `theStateOfTheFacadeIsCapturedAndRestoredWhenACasterDrawsThroughIt` (un caster de la façade : le test de profondeur est allumé pendant ses dessins dans chaque cascade et rendu comme l'appelant l'avait laissé, éteint ou allumé) et `theStateOfTheFacadeIsNotCapturedWhenOnlyTheRenderApiDraws` (l'API seule : rien n'est capturé, ce qu'un caster y a laissé reste ; vérifié en forçant la capture : le test échoue). **Raison corrigée** : le message de `e9f094e` et le commentaire de `EngineShadow.renderMaps` disaient que la capture « rendait l'état de la façade après chaque passe » (11 restitutions par frame dans les scènes du champ de tir). C'est faux : les ≈ 11 restitutions sont celles de **gale**, à chaque fermeture de passe (`GlRenderPass.close`, voir plus haut) ; la capture et sa restitution ne sont que deux entrées de la façade, `OpenGL.restoreState` rendant l'état de gale à la façade **une fois par frame**. `e9f094e` en ôte donc une par frame et deux entrées de la façade, pas onze ; il reste juste (ne pas entrer dans la façade quand rien ne s'en sert). Le commentaire est corrigé (`059b88c`).
3. **La restitution paresseuse n'a été jouée que sur 4 scènes (risque, documentation).** Écrit ci-dessus (§10 R4.2h, « Restitutions par frame ») et dans le plan de R4.6 (§8) : l'essai de gale sans `restoreForFacade` à `GlRenderPass.java:557` et `GlFrame.java:146` n'a été joué que sur `village_day`, `range`, `scope` et `pause` ; avant que R4.6 l'adopte, il se rejoue sur `scene-check.sh` d'ege et une session d'éditeur, car les liaisons brutes de `ResourceProgram.java:190` et `:530`, `OpenGL.unbindBuffer:1860` et `OpenGL.texImage2D:2627` supposent une entrée antérieure de la façade.
4. **Le cliquet de dementia, ce n'est pas `0 / 0 / 0`.** `doc/RULES_RENDER.md` disait « `FacadeRatchetTest` : 0 / 0 / 0 » alors que le compteur caché est **11** : 10 usages du `ResourceVirtualArrayObject` de gale (`ObstacleRenderer` 6, `ObstacleShadowCaster` 4 : les tampons de sommets des obstacles, qui n'appellent rien de la façade) et l'import de `FrameCapture` dans `CaptureRun` (la capture de l'image). Corrigé et expliqué dans le document ; §10 R4.2h le disait déjà (« cachés 11 »).
5. **L'avertissement du voile est par site d'appel.** `ViewPass.warnIfUnderAVeil` (`ViewPass.java:300`) se taisait pour tout le processus après un premier avertissement : un second widget qui ouvrait `ViewPass.open` sous un voile n'était pas vu. Il est dit **une fois par site d'appel** (la classe, la méthode et la ligne de l'appelant de `open`, lus à la pile : seulement quand un voile existe, donc hors du chemin de régime) et le message nomme le site. `ViewPassTest.aViewOpenedOnTheWindowUnderAVeilIsToldOncePerCallSite` compte les avertissements : aucun sur la fenêtre, un au premier appel, **toujours un après deux appels de plus du même site**, deux avec un autre site, toujours deux après un second appel de celui-ci.

**Preuves** (arbres égaux à `origin/develop` avant mes commits, Maven privé). GL à 0 px, rien de réenregistré : dementia `reference-images.sh compare` `REF_FUZZ=0 REF_MAX_PIXELS=0` **9 scènes** (et **9** sous SDL, `REF_WINDOW=sdl`), `scene-bench.sh compare` **5 scènes**, ewol `ui-reference.sh compare` **24 scènes**, ege `scene-check.sh compare` **6 scènes** + le contrôle de `widgetoff` (137 px sur 150 permis, 1 à 2 niveaux ou plus, 34 niveaux : comme avant). Les deux éditeurs : compilés et lancés 25 s, la vue 3D dessinée, 0 px contre les jars d'avant. Suites, chacune une fois, en arrière-plan, par `lourd` : ege **342** tests (334 + 8 : `FacadeDepthTest` 3, `ComponentRenderFacadeTest` 2, le ciel 1, `TestEngineShadowPass` 2 ; `ViewPassTest` reste à 22), 0 échec ; dementia **3541** tests (3540 + 1 : la sonde de `CaptureRunTest`), 0 échec. **Installations** : ege, gale, etk, ewol, eFlora et eMapRender installés avec `clean install -DskipTests` dans mon dépôt Maven privé depuis des arbres égaux à `origin/develop` (puis ege, dementia et gale dans `~/.m2` après la poussée).

### R4.2i : le jeu entier sous Vulkan, comparé aux références GL (2026-12-08)

| Dépôt | Commits |
|---|---|
| dementia | `808fe995` `[TEST]` Compare the full frame of the game on Vulkan against the OpenGL references, region by region ; `9f057866` `[TEST]` Play the game on lavapipe for a few hundred frames through its debug API ; `9f6f685d` `[TEST]` Compare the connectors of the weapon list one row down on Vulkan, with the exact bounds (corrections de revue : les connecteurs `bars` comparés une rangée plus bas, bornes exactes, `REF_SCENES`) |
| gale | ce commit `[DOC]` |

ewol n'a rien à ajouter : ses images sous Vulkan (`ui-reference-vulkan.sh`, 23 scènes dans leurs bornes) datent de R4.2f et R4.2g.

**L'outil.** `reference-images.sh compare --backend vulkan [SCENE...]` (`lourd -c`, sans Xvfb ni X) joue chacune des 9 scènes de dementia, **le jeu entier** (`--capture`, HUD d'ewol, menus, insets, voile de la pause compris), `-Dgale.backend=vulkan -Dgale.window=headless -Dgale.vk.device=cpu -Dgale.vk.windowSamples=1 -Dgale.vk.pipelineCache=off`, lavapipe seul (`VK_DRIVER_FILES`, couches implicites coupées, jamais `GALE_VK_ALLOW_GPU`). Chaque scène est tirée deux fois : avec `-Dgale.debug=true` (validation et validation de synchronisation, **0 message exigé** : le journal de `VkDebugMessenger`, sans les notes du chargeur sur les couches coupées) puis sans, et les deux fichiers doivent être **égaux à l'octet**. La comparaison aux références GL se fait **sur les canaux de couleur, région par région**, avec les fonctions de `scene-bench.sh` (`within_regions` : pour chaque région un nombre de pixels, un plafond de niveaux et un histogramme à 2, 3 et 6 niveaux ; hors régions un histogramme `N1 N2 N3 N6 N11` et un **sixième seau `N100`**, nouveau, qui ferme le seau ouvert : un pixel à 255 échoue partout). Les bornes (`VULKAN_REGIONS_scène`, `VULKAN_REST_scène`, `VULKAN_ALPHA_scène`) sont celles du script, **mesurées et exactes** (les tirages sont égaux à l'octet : aucune marge, un pixel de plus est une nouvelle différence), avec leur cause écrite au-dessus ; la seule marge est `VULKAN_DRIFT` (pixels, **0 par défaut**, ajoutés aux pixels de chaque région, au premier seau du reste et à chaque compte d'alpha), à donner sur la ligne de commande pour une autre version de Mesa qui arrondit quelques pixels dans l'autre sens, jamais dans les tables. `selftest` vérifie en plus les régions, le sixième seau, le compte d'alpha et la lecture du journal de validation (cas positifs et négatifs). L'état de sortie est celui de `scene-bench.sh` (0, 1, 2, et 3 quand une scène nommée, sur la ligne de commande ou par `REF_SCENES`, est ignorée : `REF_SCENES=night_fog_msaa` seule ne vérifie rien et sort 3 ; `selftest` le vérifie) ; une panne de JVM écrit `OUTDIR/hs_err_…log`, sans fichier core.

**8 scènes sur 9 tournent ; `night_fog_msaa` ne tourne pas, comme dans le banc** : le JVM meurt (SIGSEGV à l'adresse 8, dans le code JIT d'un shader de fragment, un fil de travail de `libvulkan_lvp`, aucun message de validation avant), la même signature que celle du banc (R4.5f : `surface.frag` lisant une vraie carte d'ombre dans un pipeline à 4 échantillons). Ignorée par `SKIP` puis `SKIPPED:` ; `REF_VK_ALL=1` la tente.

**Mesures** (canal le plus différent, sans tolérance, contre les 518 400 pixels ; deux exécutions du script, chacune deux tirages : **quatre fichiers égaux à l'octet par scène**, les bornes tenues partout ; 0 message de validation, synchronisation comprise, avec et sans debug) :

| Scène | px | niveaux max | régions (px, niveaux max) |
|---|---|---|---|
| `village_day` | 95 | 83 | `edge` 28 (28) ; `hud` 1 (5) ; reste 66, dont 47 à 2 niveaux ou plus, 34 à 11 ou plus |
| `night_fog` | 102 | 44 | `hud` 1 (1) ; reste 101, 12 à 2 ou plus, 9 à 11 ou plus |
| `menu` | 11 | 1 | `text` 11 (1) ; `hud` 0 |
| `range` | 651 | 59 | `bars` 97 (9) ; `glow` 286 (4) ; `side` 91 (5) ; `viewmodel` 94 (1) ; `gradient` 68 (1) ; `hud` 1 ; reste 7 |
| `range_impacts` | 1 086 | 60 | `bars` 6 (35) ; `edge` 86 (3) ; `viewmodel` 680 (5) ; `hud` 62 (46) ; reste 128, 9 à 11 ou plus |
| `scope` | 552 | 132 | `bars` 64 (9) ; `panel` 404 (6) ; `reticle` 20 (132) ; `text` 16 (1) ; `hud` 1 ; reste 7 |
| `underwater` | 46 | 9 | `hud` 1 ; reste 45 (44 à 1 niveau) |
| `pause` | 25 | 30 | `popup` 1 (1) ; `hud` 1 (2) ; reste 23, 5 à 11 ou plus |

`village_day` et `night_fog` donnent **exactement les mêmes 95 et 102 pixels que le banc** : le HUD n'ajoute rien de lui. Les chiffres de R4.2h (95, 651, 25) sont retrouvés. Les images d'ewol et du HUD sont proches de 0 : `hud` 0 à 1 pixel (de la 3D vue à travers un panneau translucide, pas un pixel d'ewol) sauf `range_impacts` (62 px : le contour de l'arme à 46 et 24 niveaux, derrière le panneau des munitions) ; la pop-up de la pause (le voile, le cadre, les boutons) à 1 pixel à 1 niveau ; le menu : 11 pixels de bords de texte à 1 niveau.

**Les causes** (détail au-dessus des tables du script). (1) *Bords de la géométrie* (le reste de chaque scène, `edge`) : des pixels isolés, 1 ou 2 par arête, jusqu'à 83 niveaux là où deux surfaces se touchent ; **mesuré** : sur les pixels à 11 niveaux ou plus (62 dans `village_day`, 9 dans `night_fog`, 141 dans `range_impacts`, 5 dans `pause`), tous sauf 12, 3, 0 et 1 ont exactement la couleur (à 2 niveaux près) que GL dessine sur l'un de leurs 8 voisins : l'arête est de l'autre côté du pixel, une égalité du test de couverture que les deux pilotes départagent à l'opposé (le Y et la profondeur de clip de GL et de Vulkan ne donnent pas les mêmes arrondis aux positions). Ce n'est **ni la profondeur** (D24 des deux côtés : `X8_D24_UNORM_PACK32` sur lavapipe, aucune substitution par D32F n'est journalisée ; des pixels d'arêtes, non des surfaces), **ni le MSAA** (la fenêtre a 1 échantillon ; la scène à 4 échantillons n'est pas dessinée), **ni le filtrage des ombres** (voir les dégradés). (2) *Les barres* (`bars`, 104 à 131 px, 63 niveaux au plus, tous à 6 niveaux ou plus, avant le décalage) : la barre horizontale du connecteur des armes d'une même touche (`drawWeaponList` : un `rect` de 12 x 2 et le bas de sa tige, pas un glyphe de police), épaisse de deux rangées, tombe **une rangée plus haut** sous Vulkan (mesuré sur la barre de `range` : les rangées 298 et 299 sous GL, 297 et 298 sous Vulkan) : le bord du quad est sur le milieu d'une rangée de pixels, la même égalité que ci-dessus et que les rangées isolées des boutons et des images d'ewol sous Vulkan (R4.2g, `ui-reference-vulkan.sh`). La région est de genre `rectnear` sur les six places où un connecteur peut être dessiné (x 604 à 615 et 784 à 795, rangées y0 + 4 à y0 + 6) : le script y prend l'image Vulkan une rangée plus bas quand cela laisse moins de pixels à 6 niveaux ou plus, et les bornes sont le compte exact de ce qui reste (97, 6 et 64 px). Ce n'est pas 0 : le fond derrière la ligne (la 3D vue à travers le panneau) ne suit pas la ligne, et la rangée déplacée diffère de GL jusqu'à 9 niveaux (35 dans `range_impacts` : deux pixels du souffle contre la tige), alors que la ligne est à 43 niveaux ou plus de son fond. Un connecteur qui disparaît ou se déplace de deux rangées laisse 24 pixels ou plus à 6 niveaux ou plus par place, au-dessus des bornes ; **vérifié** : le dessin du trait horizontal retiré dans `HudRenderer` (essai local, jamais commis) fait échouer `range`, ce que l'ancienne borne d'environ 104 px à 61 niveaux laissait passer. (3) *Les bords de texte à 1 niveau* (`text` : le menu, 11 px, tous un niveau plus sombres sous Vulkan ; `scope`, 16 px, rouge + 1) : l'échantillonnage bilinéaire de l'atlas et le mélange de sa couverture arrondis dans l'autre sens ; aucun autre pixel des textes du HUD et des menus ne bouge. (4) *Les dégradés* (`glow` 286 px et `side` 91 px des insets de `range`, `gradient`, `panel` de `scope` 404 px, 6 niveaux au plus) : des différences de 1 à 6 niveaux **des deux signes en nombre égal** (`glow` : 97 en plus et 100 en moins en rouge ; `panel` : 159 et 174), sans biais : un arrondi de dégradé, pas un décalage ; la cause exacte n'est pas isolée (le banc a déjà écarté le filtrage de comparaison de la carte d'ombre : mêmes écarts avec les cartes lues au plus proche des deux côtés). (5) *L'arme tenue* (`viewmodel`) : dans `range_impacts`, 680 pixels sur 680 un niveau de moins **en bleu seul** (couleur ≈ 255, 219, 179, dans les effets translucides du souffle, mélangés à alpha constant) : un arrondi de ce mélange (hypothèse, non isolée, comme dans le banc). (6) `reticle` (`scope`, 20 px, 132 niveaux) : la croix de la lunette, d'un pixel d'épaisseur, décalée d'un pixel : l'égalité encore.

**L'alpha.** L'alpha d'une capture sous Vulkan **n'est pas 255** (159 à 518 164 pixels sous 255 selon la scène : `underwater` partout, le voile est mélangé en `ALPHA` sur toute la fenêtre) : la fenêtre de GL n'a pas de bits d'alpha, celle de Vulkan en a un que `captureWindow` garde, et la 3D (formes `ALPHA` d'ege, voile, effets) et le HUD de dementia mélangent dedans avec les facteurs d'alpha de `BlendState.ALPHA` (seuls ceux d'ewol sont ceux de Q-R4-17). La swapchain étant opaque, **rien n'en parvient à l'écran** : l'alpha n'est pas comparé, son compte est borné à part (`VULKAN_ALPHA_scène`, la valeur mesurée exacte : 518 164 pour `underwater`, sous les 518 400 pixels de l'image). Si une version vise une fenêtre transparente, ce compte dit où les formes d'ege et le voile devraient passer par `WINDOW_BLEND`.

**La partie jouée.** `smoke.sh` demande une fenêtre (xdotool, `import`) : il ne tourne pas sous `-Dgale.window=headless`. Nouvel outil `tools/smoke-vulkan.sh OUTDIR [IMAGES]` : le terrain d'entraînement, headless sur lavapipe (même environnement, validation et synchronisation), la frame entière tirée en boucle pendant que le joueur est piloté par l'API de débogage (`POST /api/command` `intent` : marche, tourner, pas de côté, course, saut, accroupi, tir, en boucle), puis `quit` par l'API ; passe quand l'état est 0, les ticks avancent et le joueur a bougé, 0 exception, 0 message de validation, au moins les images demandées (somme des lignes `Frames: … over the last N` du jeu). **600 images, 25 intentions, le joueur passé de (64, 256) à (25, 87) : PASS, état 0, 0 message.** Ce que cela ne couvre pas : le clavier et la souris d'une fenêtre, les menus qu'ouvrent ses événements (S1.7). **Trouvaille : lavapipe fait mourir le JVM du jeu joué avec les ombres du soleil (qualité `low` ou `high`, le défaut)**, la même signature que `night_fog_msaa` (SIGSEGV à l'adresse 8, JIT d'un shader de fragment, fil de `libvulkan_lvp`, aucun message de validation avant), mais **à 1 échantillon** : dès que le joueur marche de quelques mètres dans certaines directions (en avant avec un lacet de 40° depuis son départ sur le terrain d'entraînement ; la marche droite, la course, le pas de côté, l'accroupi et le jeu immobile passent 300 images) ; **sans les ombres du soleil les mêmes gestes passent** (`SMOKE_SHADOWS=off`, le défaut du script ; `low` ou `high` retentent). **Cause trouvée le 2026-12-08 : un défaut du JIT de lavapipe, pas de notre code** (`RENDER_R4_GAME.md` §9). Ni la carte d'ombre ni le nombre d'échantillons ne comptent (les 8 scènes de référence lisent de vraies cartes d'ombre sous Vulkan, à 1 échantillon, sans faute) : dans la boucle de `selectCascade`, la lecture de `in_cascadeSplits[i - 1]`, dans la branche qu'aucun pixel ne prend à `i == 0`, passe par le pointeur de descripteur du bloc `View` du pixel 0, nul quand ce pixel a sauté la branche des ombres ; d'où la dépendance au chemin (une face proche, en cascade 0, dont les pixels se partagent entre cette branche et l'autre). Reproduit hors du jeu (un triangle, un bloc uniforme, aucune texture) ; un contournement de shader a été essayé (la partie avec les ombres passe alors), non appliqué.

**Filets sous GL, rien de réenregistré.** dementia 9 scènes à 0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`), scene-bench 5 à 0 px, ewol `ui-reference.sh` 24 à 0 px, ege `scene-check.sh` 6 à 0 px (plus la vue `widgetoff` contre `widget`, inchangée, dans sa borne) : aucune référence GL réenregistrée.

**Suite.** dementia **3541 tests**, 0 échec, 0 erreur (3540 avant le rebase sur `e4e090c8`, qui ajoute un test, la sonde de `CaptureRun` ; le lot n'ajoute aucun test Java, c'est de l'outillage), une fois, en arrière-plan, par `lourd`. `reference-images.sh selftest` : « every count is right ». Après le rebase sur `origin/develop` (CaptureRun, sonde des replis d'ege), la comparaison Vulkan refaite : 40 PASS, exit 0, octets égaux à ceux d'avant.

**Installations.** dementia installé dans `~/.m2` avec `clean install -DskipTests` depuis un arbre égal à `origin/develop` après la poussée ; le reste n'a pas changé (gale : documentation seule).

**Reprise du 2026-12-08 : le contournement de `selectCascade` est en place.** ege `csm_view.glsl` et `csm.glsl` portent la borne proche d'une cascade d'une itération à l'autre (`RENDER_R4_GAME.md` §9) ; les filets GL restent à 0 px. Ce qui change dans R4.2i : **`night_fog_msaa` est dessinée sous Vulkan** par `reference-images.sh compare --backend vulkan` (9 scènes sur 9 ; bornes mesurées : 239 px à 1 niveau ou plus, 67 à 2, 44 à 3, 17 à 6, 2 à 11, aucun à 100, dont une région `hud` de 6 px à 2 niveaux au plus, et 941 px d'alpha sous 255 ; des pixels d'arête isolés, comme les autres scènes) ; `smoke-vulkan.sh` joue le terrain avec les ombres (`low` et `high`, 600 images, 0 message) et ses ombres sont de nouveau le défaut ; le `SKIP`, le `SKIPPED:` et l'état 3 sont retirés des deux scripts. Le programme de reproduction reste pour un rapport en amont.
