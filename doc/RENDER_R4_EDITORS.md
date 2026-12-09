# Lot R4.6 : les éditeurs dessinent par l'API de rendu, et la façade s'en va

Date : 2026-12-08. Document de conception, à relire **avant tout code**. Il prolonge `RENDER_R4_EWOL.md` (R4.2, fait jusqu'à
R4.2i) pour le dernier lot de R4 : eMapFactory et eMapFactoryZeroK, laissés à la façade par la décision Q-R4-11 (« ne pas y toucher,
et les refaire dès que l'on est prêt »), puis la fin de la façade `OpenGL` et de `GlInterop` dans ewol, ege, eMapRender, dementia,
loader3d et gale. Ce que les textes d'avant décident n'est pas rediscuté : Q-R4-1 à Q-R4-10 (`RENDER_R4.md`, `RENDER_R4_GAME.md`),
Q-R4-11 à Q-R4-18 (`RENDER_R4_EWOL.md` §9), D1 à D7 (`RENDER_BACKENDS.md` : SDL3 pour le jeu, éditeurs en AWT et GL tant que Vulkan
n'est pas validé dans AWT, GL 4.5, gale-vk par FFM, gale-gl en LWJGL tant qu'il dure), Q-S1-1 à Q-S1-4 (`SDL_S1.md` : `defaultFor(OPENGL)`
reste AWT, les éditeurs ne changent pas de fenêtre, S1.7 bascule le jeu seul). Les chemins `module/…:ligne` renvoient à `develop` au
2026-12-08 : gale `a3fb24a`, ewol `4031ba0`, ege `059b88c`, dementia `9f057866`, eMapRender `89fa552`, eMapFactory `01e9052`,
eMapFactoryZeroK `4c3163d`, loader3d `b1ee10d`. Abréviations : **eMF** eMapFactory, **ZK** eMapFactoryZeroK (même arborescence de
paquets ; une ligne de ZK est notée `ZK:n` quand elle diffère).

**Pourquoi un fichier à part.** `RENDER_R4_EWOL.md` (1178 lignes) dépasse ce que l'outil de lecture rend d'un coup et ses faits
grandissent en fin de fichier. R4.6 touche huit dépôts et aura ses propres faits (§7).

## 0. En bref

- **Inventaire** (§1, méthode des cliquets, sources principales) : il reste **49 `OpenGL.` et 1 `GlInterop.`** hors de gale, et
  **184 usages cachés** (classes de la façade nommées) : eMF 2 / 0 / 25, ZK 2 / 0 / 35, ewol 10 / 0 / 3, ege 32 / 1 / 72, eMapRender
  3 / 0 / 24, dementia 0 / 0 / 11, loader3d 0 / 0 / 14 ; gale lui-même 180 `OpenGL.` et 21 `GlInterop.` hors de `OpenGL.java` (369
  usages internes) et de `GlInterop.java`. Les éditeurs ont **41 (eMF) et 56 (ZK) sites de dessin** par `ResourceColored3DObject`
  (traits, triangles, cylindres, cônes, sphères, capsule), plus le plan d'eau (`WaterPlane`) et le fond des étiquettes 3D ; leur
  terrain, leurs maillages, la grille, les lumières, les effets de sélection passent déjà par l'API (composants d'ege), sauf le terrain
  texturé de ZK (constructeur à deux `Uri` de `ComponentRenderMeshTextured`, façade seule). La sélection est un lancer de rayon sur
  le CPU : **aucune relecture de pixels**. Aucun `org.lwjgl`, aucun AWT hors des images.
- **La cible** (§2) : les dessins de `onDrawScene` et des outils passent par le `ShapeRenderer` d'ege dans la passe de la vue, au
  travers d'une classe d'ege aux **mêmes signatures** que `ResourceColored3DObject` (`ViewShapes`) : un changement de type par
  fichier dans les éditeurs, les appels inchangés. Les étiquettes prennent la projection et la caméra de la vue
  (`drawMatrix(P, V, modèle, profondeur)`, qui existe). Ensuite : plus de bloc de la façade dans `Ege3DSceneWidget`, plus de
  `FacadeHandOff` ni de `drawMatrix(Matrix4f, boolean)` dans ewol, plus de replis de la façade dans ege et eMapRender (composants,
  ciel, lanceurs d'ombre, `FacadeDepth`, `TransformRender`), et **la façade supprimée** de gale avec `GlInterop`, les ressources
  héritées et la restitution (`restoreForFacade`) ; ce dont le backend GL a besoin (constantes, suivi d'état) entre dans `render.gl`,
  **seul paquet où `org.lwjgl` reste**.
- **Pixels** (§3.4) : 0 px sous GL partout **sauf trois classes nommées**, montrées et approuvées avant tout réenregistrement :
  *contact* (les dessins des éditeurs passent de la profondeur [-1, 1] de la façade à [0, 1] : la ligne d'eau, les surfaces posées sur
  le terrain), *profondeur du texte* (si Q-R4-20 (a) : `LEQUAL` sans écriture), *état hérité* (si la sonde en trouve).
- **Filets d'abord (R4.6a)** : des images de référence **commises** des deux éditeurs (`tools/editor-reference.sh`, une application de
  test scriptée, horloge figée : le harnais `ScriptedEditor` de R4.3h et R4.4b vivait hors des dépôts et sa source est perdue), le
  cliquet des éditeurs à quatre compteurs (aujourd'hui `OpenGL.` et `GlInterop.` seuls), la sonde (état appliqué par dessin de la
  façade, entrées, restitutions et replis par frame).
- **Sous-lots** (§4) : R4.6a filets ; R4.6b formes de la vue dans ege ; R4.6c l'eau et le terrain texturé de ZK ; R4.6d eMF ;
  R4.6e ZK ; R4.6f ewol et le bloc de la façade d'ege ; R4.6g les replis d'ege et d'eMapRender ; R4.6h la fin de la façade dans gale ;
  R4.6i les éditeurs sous Vulkan et SDL (selon Q-R4-21). Tous les cliquets de façade finissent à 0 puis disparaissent avec les classes
  qu'ils comptent ; la question restitution paresseuse ou immédiate tombe d'elle-même (Q-R4-26).
- **État au 2026-12-09 : R4.6 est terminé** (a à i, §7). Les éditeurs dessinent par l'API de rendu, la façade n'existe plus, les éditeurs sont
  prouvés sous SDL + GL (0 px) et sous Vulkan (lavapipe, bornes exactes, 0 message de validation) ; leur lancement par défaut reste AWT + GL.
- **Questions** Q-R4-19 à Q-R4-27 (§6) : pixels des éditeurs, profondeur du texte, Vulkan et SDL pour les éditeurs, suppression ou
  reste de la façade, portage tel quel ou refonte, ordre avec S1.7, ege sans ses shaders, restitution d'ici la fin, nom de
  `ResourceVirtualArrayObject`.

## 1. Inventaire (develop, 2026-12-08)

### 1.1 Compteurs

Méthode des cliquets (`FacadeRatchetTest`) : commentaires, chaînes et blocs de texte retirés, imports écartés,
`(?<![\w$])OpenGL(?:\.|::)` et `GlInterop` comptés. Deux motifs « cachés » coexistent : celui d'ewol et de dementia (imports de
`gale.backend3d` + mentions de `ResourceProgram`, `ResourceVirtualArrayObject`, `VertexArray`, `ResourceColored3DObject` + accès aux
programmes par nom), et l'ancien d'ege et d'eMapRender (imports de `backend3d` + `ResourceColored3DObject` + uniforms par nom dans
les fichiers qui nomment `ResourceProgram`). Le compteur d'appels de dessin d'ewol : `bindForRendering`, `unBindForRendering`,
`renderArrays`, `getRendererId`. Mesuré par un script de scratch qui reproduit les deux méthodes ; il retrouve **exactement** chaque
plafond commis.

| Dépôt | `OpenGL.` | `GlInterop.` | caché (motif du cliquet) | caché, motif d'ewol | appels de dessin | cliquet commis |
|---|---|---|---|---|---|---|
| eMapFactory | **2** | 0 | — | **25** | 0 | `OPENGL_CEILING = 2`, `GL_INTEROP_CEILING = 0`, pas de caché |
| eMapFactoryZeroK | **2** | 0 | — | **35** | 0 | idem |
| ewol | 10 | 0 | 3 | 3 | 0 | 10 / 0 / 3 / 0 |
| ege | 32 | 1 | 72 | 123 | 113 | 32 / 1 / 72 |
| eMapRender | 3 | 0 | 24 | 36 | 26 | 3 / 0 / 24 |
| dementia | 0 | 0 | 11 | 11 | 0 | 0 / 0 / 11 |
| loader3d | 0 | 0 | 14 | 14 | 6 | 0 / 0 / 14 |
| gale (hors `OpenGL.java`, `GlInterop.java`) | 180 | 21 | — | — | — | 180 / 21 |

Sources de test (pas comptées par les cliquets, à porter ou supprimer avec la façade) : gale **270 `OpenGL.` / 63 `GlInterop.`**
(`RenderApiCheck` 101 / 13, `FacadeModeTest` 64, `FacadeApplication` 44, `GlDeviceSmoke` 31 / 35, `GlFlagsTest` 24,
`FacadeBufferUpdateTest` 0 / 12, …) ; ege **99** (`ShapeRendererTest` 16, `MeshDrawerTest` 15, `SkyboxDrawerTest` 14,
`FacadeDepthTest` 12, `SceneCheckApplication` 11, `TestEngineShadowPass` 10, …) : surtout « le dessin de l'API rend à la façade son
état », plus l'application de `scene-check` qui efface par la façade ; ewol **40** (`FacadeHandOffTest` 27, `UiFrameTest` 9,
`UiReferenceScenes` 4 : la scène `billboard_text`) ; dementia, eMapRender, loader3d, éditeurs : 0 `OpenGL.`.

ewolmaterialdesign, esvg, eArchi, eFlora, eFauna, ephysics, eMap et etk ne nomment aucune classe de la façade (copies partagées).

### 1.2 Les éditeurs : ce qu'ils dessinent par la façade

Tout passe par **`ResourceColored3DObject`** (gale, `resource/ResourceColored3DObject.java`, 624 lignes, programme `simple3D`), sauf
deux appels directs. Ce que fait chaque dessin (lu dans le code) : `OpenGL.bindVertexArray(0)` ; si `depthtest`, le test de
profondeur allumé et, si `!updateDepthBuffer`, l'écriture coupée ; projection et caméra lues sur la pile de la façade
(`getMatrix`, `getCameraMatrix`) ; sommets envoyés **depuis la mémoire du client** (VAO 0, `glBindBuffer(ARRAY_BUFFER, 0)`,
`glVertexAttribPointer` : profil de compatibilité) ; mélange allumé si l'alpha est sous 1 **sans poser la fonction de mélange**
(`:105-113`) puis éteint ; après un dessin testé, écriture rendue et test éteint. `drawLine` (`:463`) dessine des **paires**
(`RenderMode.LINE`) ; les autres des triangles. `drawCone`, `drawSphere`, `drawCapsule`, `drawSquare`, `drawTriangle(s)` et
`drawCylinder` à 6 ou 7 arguments sont figés à (écriture, test) ; `drawTriangles` à 4 arguments ajoute **(0, 0, 0,1)** à chaque
sommet (`:597`), soit un décalage **horizontal** dans les éditeurs, où `y` monte : gardé tel quel (§2.1).

Sites d'appel (relevé du code ; T = alpha sous 1, mélangé ; O = opaque ; drapeaux = `updateDepthBuffer, depthtest`) :

| Méthode | eMF | ZK | Drapeaux, mode |
|---|---|---|---|
| `drawLine` | 14 | 15 | `false, true` (testé, non écrit), paires de sommets |
| `draw` (5 arguments) | 5 | 5 | `false, true` ; dont le fond des étiquettes (`BillboardText3D:100`) |
| `drawCylinder` | 7 | 13 | surtout `false, true` ; `ToolFog:1056` `true, true` ; `ToolSpawnPoint:699` écrit si opaque |
| `drawCone` | 4 | 8 | figé `true, true` |
| `drawSphere` | 5 | 7 | figé `true, true` |
| `drawTriangles` | 5 | 6 | figé `true, true` ; 4 arguments : décalage (0, 0, 0,1) |
| `drawCapsule` | 1 | 1 | figé |
| `drawSquare` | 0 | 1 | figé |
| **total** | **41** | **56** | plus `WaterPlane.draw` (1) et `BillboardText3D.draw` (2 appels de `ToolMapHeight` ; le fond est compté dans `draw`, le texte passe par ewol) |

Ces totaux comptent **3 sites morts** (aucun appelant, voir « Code mort » plus bas : `ToolMapHeight:1274` un `drawLine`, `ToolMapHeight:1508`
un `drawTriangles`, `BrushOverlayRenderer:48` un `drawCone` ; ZK `:1275`, `:1509`, `:48`) : **38 sites vifs** dans eMF, **53** dans ZK. Le
cliquet (§7, « R4.6a : corrections ») compte les 41 et les 56, morts compris, et baisse avec les fichiers portés.

**Aucun dessin des éditeurs ne passe `depthtest = false`** (relevé ; la sonde le confirme, §3.3) : l'état de profondeur « hérité »
qu'un tel dessin prendrait (testé avant le premier dessin testé de la frame, non testé après, parce que `ResourceColored3DObject`
éteint le test en sortant) ne les touche pas.

Par fichier (eMF ; ZK = eMF + 1 ligne environ à partir de `ToolMapHeight:1126`) :

- `ApplScene` (`onDrawScene:468-485`, ZK `:472-495`) : `WaterPlane.draw` (`:474`, T, alpha 0,35), guides de symétrie (`:515`, traits
  de 65 points élevés de 0,3, T), normales (`:524`, un `drawLine` par tronçon de terrain, potentiellement des centaines de milliers
  de sommets), puis `currentTool.onDraw(map)` hors du mode test. ZK ajoute `drawMetalSpots` (`:550`, `:555` cônes, alpha 0,85) et
  `drawGeoSpots` (`:582` cylindre alpha 0,7, `:588` sphère alpha 0,9).
- `Ground:419` (ZK `:421`) : cônes du pinceau, O (appelé par `ToolMapHeight:787` ; `ToolContext:95`, qui l'appelait aussi, est mort).
- `tools/ToolMapHeight` (`onDraw:762`) : bande et disques min / max du pinceau (`:795`, `:803`, `:810`, T) ; segments épais
  (`:1068`), lignes de chute (`:1082`, T), cônes repères (`:1107`, T) ; marqueurs (`:1260` T, `:1516` O) ;
  contours de rampe (`:1305`, `:1320`) ; **damier** de la rampe, du polygone et du chemin (`drawCheckerMesh:1453`,
  **`OpenGL.blendFuncAuto()` à `:1489`** (ZK `:1490`), puis `drawTriangles` à 4 arguments `:1491`, `:1494`, O) ; étiquettes
  (`BillboardText3D.draw` à `:1358` et `:2779`) ; contour du chemin (`:2923`).
- `tools/ToolWater` `:105` (trait T), `:110` (sphère T) ; `tools/ToolSpawnPoint` `:685`, `:699`, `:703`, `:709` ; `tools/ToolFog`
  `:978`, `:1013` (remplissages T), `:979`, `:997`, `:1030`, `:1046` (traits), `:1056`, `:1058` (O) ; `tools/ToolObstacle` `:797`,
  `:831` (remplissages T, alpha 0,12 à 0,5), `:798`, `:832` ; `tools/ToolTexturePaint` `:548`, `:600` (disques T, `drawTriangles` à
  décalage nul) ; `tools/ToolObjectPlacer:132` (sphère d'aperçu T).
- ZK seul : `ToolStartBox` (`:180` remplissage T, `:194`, `:203`), `ToolMetalMap` (`:237`, `:258` carré), `ToolMetalSpot` (`:337`,
  `:349` anneaux T, `:357`, `:360`), `ToolGeoSpot` (`:223`, `:230`).
- **Code mort** (aucun appelant, relevé par une recherche des noms dans `src/main`) : `ToolContext.drawBrushOverlay:93` (son `:95` appelle
  `Ground.drawDynamicElement`, qui reste vif par `ToolMapHeight:787` : ce site-là n'est pas un dessin de plus), `rendering/BrushOverlayRenderer.java:26`
  (le `drawCone` de `:48`), `ToolMapHeight.drawQuadFilled:1498` (le `drawTriangles` de `:1508`) et **`ToolMapHeight.drawGroundLine:1263`**
  (le `drawLine` de `:1274` : une version d'avant du tracé au sol, que ce paragraphe donnait à tort pour un site vif). Les quatre
  partent avec leur fichier, ou sans lui, en R4.6d ; aucune image ne les montre.
- `tools/BillboardText3D.java` (152 lignes, identique dans les deux) : caméra lue sur la façade (`:77`,
  `invertCameraRotation(OpenGL.getCameraMatrix())`), modèle `T(pos) · R(caméra⁻¹) · S(unités par pixel) · T(-l/2, -h/2)` (`:81-85`),
  fond (deux triangles, marge de 15 %, `draw(…, false, true)`, `:90-100`), puis `text.drawMatrix(modèle, true)` (`:104`), le chemin
  d'ewol qui lit la projection et la caméra de la façade et **dessine déjà par l'API** (`ewol.text.depth`, `LESS` avec écriture). Le
  commentaire de `:103` (« sans écriture de profondeur ») contredit le drapeau.
- `ToolMapHeight:1486-1489` : `blendFuncAuto` est là parce que `ResourceColored3DObject` allume le mélange sans poser sa fonction ;
  les couleurs du damier sont opaques (`:1443-1444`) mais le mélange est allumé (hérité) et le shader écrit l'alpha 0,3 : le damier est à 30 % (§7 « R4.6b : corrections »). Ce que la sonde a trouvé
  ensuite, et ce que ce paragraphe disait faux (« le mélange n'est pas allumé pour lui »), est au §7, « R4.6a : corrections » : le
  mélange **est** allumé.

### 1.3 Ce que les éditeurs dessinent déjà par l'API

Par les composants d'ege, dans la passe de la vue (`Ege3DSceneWidget`) : le terrain plat (`ComponentRenderMeshFlatColor` avec
`terrainFlat`, `ApplScene:155`), le fil de fer et la surcouche (`ComponentRenderMeshWireframe` et `WireframeRenderer` avec
`terrainFlat` et `wireframeOverlay`, `:65`, `:71`, `:153`, `:170`), le terrain texturé d'eMF (`MapSceneBuilder:452` :
`basicTexturedNative`), les maillages à palette (`ComponentRenderMeshPalette` avec `basicPalette` : `ToolObjectPlacer:85`,
`MapProject:450`, `DeleteEntityAction:39`), la grille (`addGenericGird`, `wireColorNative`), les lumières (`ComponentLightSun`), la
sélection (`ComponentPostProcess`, `OutlineEffect`, `AdditiveOverlayEffect` : `ToolObjectSelector:288-295`, `:321-323`). Les
programmes `terrainFlat`, `wireframeOverlay` et `basicPalette` sont **hérités** : le périphérique GL les dessine par l'API en
dialecte hérité (`LegacyReflection`, `RENDER_API.md` §5.4), **sous GL seulement**. Sous Vulkan ils retomberaient sur la façade, qui
y lève : rien ne serait dessiné.

**L'exception : le terrain texturé de ZK** (`ApplScene:148-150`, constructeur à deux `Uri` de `ComponentRenderMeshTextured`,
`basicTextured`) dessine **par la façade seule**, exprès (`eMapRender/…/ComponentRenderMeshTextured.java`, javadoc du constructeur) :
la profondeur de l'API est en [0, 1], celle de la façade en [-1, 1], et le plan d'eau de ZK passe par la façade ; là où l'eau coupe le
terrain, 5 à 6 pixels changeaient de côté (mesuré en R4.4b). eMF, dont le terrain texturé est passé à l'API, a ces 6 px, acceptés le
2026-12-05 jusqu'à ce que `WaterPlane` passe à l'API.

**Sélection et relecture.** Tout est lancer de rayon sur le CPU : `getRayFromScreen` (8 outils d'eMF, 12 de ZK),
`Ground.intersectRay` (eMF `:430`, ZK `:471`, marche le long du rayon), `ToolObjectSelector.findEntityAtRay:339-364`
(`Ray.intersectTriangle`), les poignées de `ToolMapHeight` (`:1746`, `:1954`, `:2506`). Aucun `readPixels`, `FrameCapture` ni
`captureWindow`. **AWT** : images seulement (`BufferedImage`, `ImageIO`, `Graphics2D` des exports et de la minicarte calculée sur le
CPU). **LWJGL** : aucun import (`LwjglImportRatchetTest`, liste vide). Démarrage : `EMapFactory.java:14` → `Gale.init()` → `Ewol.run`,
taille 1600 × 1200 (`Appl.java:34`), aucune propriété `-D` lue ; la fenêtre est celle que gale choisit (AWT pour GL, Q-S1-2).

### 1.4 ewol : 10 / 0 / 3 / 0

- `widget/FacadeHandOff.java` (8 `OpenGL.`, 2 cachés) : `wanted:40` (un widget `DrawsThroughFacade`), `give:49` pose le viewport, la
  projection et la caméra de la portée de `UiFrame`, allume le mélange en `blendFuncAuto` et éteint le test de profondeur
  (`:59-65`) ; appelé par `Widget.drawInClip` (`Widget.java:3227`, `:3250`) et `ScrollableWidget` (`:669`, `:683`).
- `widget/DrawsThroughFacade.java:18` : le marqueur `@Deprecated`, porté par `Ege3DSceneWidget` seul (et `ForeignDrawWidget` des
  tests).
- `compositing/CompositingText.java:186-188` : `drawMatrix(Matrix4f, boolean)` lit `OpenGL.getMatrix()` et `getCameraMatrix()` puis
  appelle `drawMatrix(projection, caméra, modèle, profondeur)` (`:199`), qui existe ; abstrait dans `TextBase.java:192`. Seuls
  appelants : `BillboardText3D:104` des deux éditeurs et la scène `billboard_text` d'ewol (`UiReferenceScenes.java:817-825`).

### 1.5 ege : 32 / 1 / 72

| Fichier | `OpenGL.` | `GlInterop.` | caché | Ce que c'est |
|---|---|---|---|---|
| `shadow/ShadowMapResources.java` | 10 | 1 | 11 | lanceurs d'ombre de la façade : `GlInterop.glName` de la carte d'ombre pour les receveurs de la façade (`:127`), `FacadeMesh` (`:145`, `:153` : les entités projettent par la façade quand le programme natif de profondeur manque, un build `-Dexec.skip`), `beginFacadeDraws:195-212` (test, décalage de polygone (1, 1)), `renderFacadeCasterDepth:223-229`, `endDepthPass:272-286`, `CallerState:344-361` |
| `widget/Ege3DSceneWidget.java` | 6 | 0 | 2 | bloc de la façade d'`onDraw` (`:163-200`) : `push`, projection, viewport de la vue, test de profondeur, `pass.begin()` pour que la façade dessine dans la passe, `pop` ; `implements DrawsThroughFacade` (`:43`) |
| `engines/EngineSkybox.java` | 4 | 0 | 12 | repli du ciel (`renderThroughFacade:225-252`, `LEQUAL`, `cubeVao`) quand il n'y a ni passe, ni projection, ni programme natif ; entouré de `FacadeDepth` (`:206`) |
| `render/FacadeDepth.java` | 4 | 0 | 2 | test de profondeur des replis (`:49-64`), et ses compteurs (`draws`, `turnedOn`, `untested`) que lit la sonde de dementia |
| `components/part/TransformRender.java` | 2 | 0 | 9 | projection et caméra lues sur la façade (`:28-29`) pour les replis |
| `Environement.java` | 2 | 0 | 1 | `bridgeToFacade:649-656` (appelé `:625`) : la projection et la caméra de la vue sur la pile de la façade |
| `engines/EnginePostProcess.java` | 2 | 0 | 2 | viewport d'une vue sans rectangle lu sur la façade (`:221`) |
| `render/SceneView.java` | 1 | 0 | 2 | `fromFacade:51`, `facadeUsable` |
| `components/ComponentRender.java` | 1 | 0 | 1 | `flushFacadeFlags:162`, `drawThroughFacade:173`, `facadeUsable(quoi)` |

Cachés seuls : les écrivains d'uniforms des replis (`LightRender` 23, `ShadowRender` 14, `MaterialRenderBase` 10, `MaterialsRender`,
`MaterialRender`, `PartRenderInterface`), les `ComponentRender*` (4 imports chacun), `ComponentTexture` et `ComponentTextures`
(textures `ResourceTexture` de la façade), `WireframeRenderer` (`OpenGL.RenderMode`, `:11`), `ShaderAssembler` (`OpenGL.ShaderType`,
`program():69` fait un `ResourceProgram` hérité pour les replis). L'interface `engines/ShadowCaster` garde `renderShadowDepth()`
(`:53`, façade) et `drawsThroughRenderApi()` (`:45`, faux par défaut) : **tous ses implémenteurs dessinent déjà par l'API**
(dementia `TreeShadowCaster`, `ObstacleShadowCaster` ; eMapRender `ComponentTerrainGeometry` ; ege `LabRenderer.Caster`), leur
`renderShadowDepth()` est vide. Le `ShapeRenderer` d'ege (R4.3f, 389 lignes : `begin(ViewPass, projection, vue)`, `triangles`,
`lines`, `fadedTriangles`, `fadedLines`, `end`) a déjà la sémantique de `ResourceColored3DObject` (§2.1) ; l'exemple
`samples/…/shadowtest/ShadowScene.java:334-356` l'utilise depuis `onDrawScene` : c'est le gabarit des éditeurs.

### 1.6 eMapRender, dementia, loader3d

- **eMapRender 3 / 0 / 24** : repli du terrain (`ComponentRenderTerrain:214-215`, `renderThroughFacade:251-291`, dont
  `OpenGL.activeTexture` et `bindTexture2D` de la carte d'ombre `:282-288`) ; chemin de la façade de `ComponentRenderMeshTextured`
  (`:102-103`, `:144-175`, et le constructeur à deux `Uri`, façade seule) ; `ComponentTerrainGeometry` (`OpenGL.RenderMode`,
  `bindForRendering:99-101`, `renderShadowDepth():157` vide) ; **`rendering/WaterPlane.java`** (`ResourceColored3DObject` `:18`,
  `draw:27` : un quadrilatère 16 × 16, `WATER_COLOR (0,2, 0,4, 0,8, 0,35)`, `draw(…, false, true)`), utilisé par les deux éditeurs
  seulement. Programmes hérités : `basicPalette`, `basicTextured`, `terrainFlat`, `wireframeOverlay` ; natifs : `basicTexturedNative`,
  `terrainNative`.
- **dementia 0 / 0 / 11** : `ResourceVirtualArrayObject` comme magasin de sommets de l'API (`ObstacleRenderer`,
  `ObstacleShadowCaster`, `SurfaceProgram` : `drawInfo()`), et `capture/CaptureRun.java` (`backend3d.FrameCapture` `:11`, `:42-43` ;
  la sonde des replis d'ege, `FacadeDepth.draws()` `:52-54`, `:88`).
- **loader3d 0 / 0 / 14, 6 appels de dessin** : `ResourceVirtualArrayObject` et `OpenGL.RenderMode` (4 fichiers de `resources/`,
  dont `ResourceStaticMesh.topologyOf`, qui convertit déjà en `render.Topology`) ; les méthodes de dessin de la façade de
  `ResourceStaticMesh` (`bindForRendering:83`, `renderArrays:203`, `unBindForRendering:236`), appelées par les replis d'ege
  (`ComponentRenderColoredStaticMesh:106`, à confirmer en R4.6g).

### 1.7 gale

- `backend3d/OpenGL.java` (2764 lignes) : état global (drapeaux différés appliqués par `updateAllFlags()` dans `drawArrays:765` et
  `drawElements` ; `enable:793` ne fait que noter), pile de matrices, `FacadeMode` (lève sous Vulkan, ne fait rien sous le backend
  nul), `RenderMode`, `ShaderType`, `Flag`, `StateFlag`, `Usage`. Le reste de `backend3d` : `GlState` (533 lignes, l'état que
  `render.gl` suit), `VertexArray` (590), `FrameCapture` (166, utilisé par `render/Frame.java` et `GaleContext`), `FacadeMode`,
  `BlendFactor`, `CompareFunc`, `PolygonMode`, `PixelRect`, `TextureFormat`, `ColorBuffer`, `FramebufferAttachment`,
  `ProgramStatus` ; les jumeaux neutres existent dans `render` (`BlendFactor`, `CompareFunc`, `PolygonMode`, `PixelRect`,
  `TextureFormat`, `Topology`) et `render.shader` (`ShaderStage`).
- Utilisateurs de la façade hors d'elle (180 / 21) : `ResourceColored3DObject` 45, `ResourceProgram` 42, `test/sample2` 15 et
  `test/sample1` 11 (dans `src/main`), `VertexArray` 14 / 9, `GaleContext` 12, `ResourceTexture` 12, `ResourceTexture2` 8,
  `ResourceVirtualArrayObject` 7 / 2, `ResourceTextureCubeMap` 5, `ResourceShader` 4, `GlFacadeDefaults` 2, `ResourceManager`,
  `ResourceVirtualBufferObject`, `FrameCapture` 1 chacun ; `DeviceObjects` 0 / 9, `GlFacadeVertexArray` 0 / 1.
- `GaleContext` : `threadHasContext` / `threadHasNoMoreContext` (`:572`, `:578`, `:1025`, `:1082`), `resetFlagState:590`, `lock` /
  `unLock` (`:631`, `:699`, `:713`, `:719`), l'effacement par la façade quand l'application ne tourne pas (`:665-669`),
  `usesFacade:755`, `flushFacade:763`.
- **La restitution** : `GlStateCache.restoreForFacade` (`:1143`, seulement si `isApiTouched():519`, compte `handBacks`) appelée à
  **chaque fermeture de passe** (`GlRenderPass.java:557`), **à la fermeture de la frame** (`GlFrame.java:146`) et à **l'entrée de la
  façade** quand l'API a écrit (`OpenGL.java:1882-1884`). Des appels GL bruts, hors de la façade, supposent qu'une entrée de la façade
  a eu lieu avant eux : `ResourceProgram.java:191` et `:531` (`glBindBuffer`), `OpenGL.unbindBuffer:1861`, `OpenGL.texImage2D:2627`.
- `org.lwjgl` hors de `render.gl` : `backend3d` (7 fichiers : `OpenGL`, `BlendFactor`, `ColorBuffer`, `CompareFunc`,
  `FramebufferAttachment`, `PolygonMode`, `TextureFormat`) et `resource` (4 : `ResourceColored3DObject`, `ResourceProgram`,
  `ResourceTexture`, `ResourceVirtualArrayObject`). `RenderApiLwjglRatchetTest` tient déjà `render` (hors `render.gl`), `window` et
  `context` à 0. `render.gl` importe de `backend3d` : `GlState`, `OpenGL.Flag`, `StateFlag`, les enums à valeurs GL ;
  `render/shader/ShaderIncludes.java:12` et `resource/ShaderText.java:10` importent `OpenGL.ShaderType`.

### 1.8 Restitutions et entrées de la façade par frame

Jeu (R4.2h, sonde) : `village_day` 5, `night_fog` 6, `underwater` 6, `pause` 5, `range`, `range_impacts` et `scope` 11, `menu` 1,
**toutes faites par gale à la fermeture des passes**, aucune à une entrée de la façade. Scène `widget` d'ege : ≈ 6. Éditeurs :
**non mesuré** ; attendu au moins une entrée de la façade par vue et par frame (le premier dessin de `onDrawScene` après
`env.render`), plus une restitution par passe fermée. La restitution paresseuse (seulement à l'entrée de la façade) a donné 0 sur 4
scènes du jeu ; R4.2 voulait la rejouer sur `scene-check` et une session d'éditeur avant de l'adopter (§6, Q-R4-26 : ce n'est plus
utile).

### 1.9 Les filets qui existent

ewol `ui-reference.sh` (24 scènes, dont `billboard_text`, le chemin de la façade des éditeurs) et `ui-reference-vulkan.sh` (23),
`ui-shapes-check.sh` ; ege `scene-check.sh` (`materials`, `skybox`, `postprocess`, `debug`, `widget`, `widgetoff`) et `scene-bench` ;
dementia `reference-images.sh` (9 scènes, 8 sous Vulkan), `smoke.sh`, `smoke-vulkan.sh`, la sonde des replis de `CaptureRun` ; gale
`render-api-check.sh` ; eFlora et eArchi `lab-smoke.sh`. **Pour les éditeurs : rien de commis** : pas d'outil, pas d'image, un
cliquet sans compteur caché ; R4.3h et R4.4b ont mesuré avec un harnais hors des dépôts (`ScriptedEditor`), dont seule une classe
compilée reste dans un scratch.

## 2. La cible

### 2.1 Les dessins des éditeurs : les formes de la vue (`ViewShapes`, ege)

Une classe d'ege, `org.atriasoft.ege.render.ViewShapes`, **aux signatures de `ResourceColored3DObject`** (`create()`, `draw` à 4 et 5
arguments, `drawLine`, `drawSphere`, `drawCapsule`, `drawCone`, `drawCubeLine`, `drawCylinder` ×2, `drawSquare`, `drawTriangle`,
`drawTriangles` ×2) et à sa sémantique, dessinée par le `ShapeRenderer` d'ege :

| `ResourceColored3DObject` (façade) | `ViewShapes` → `ShapeRenderer` |
|---|---|
| `depthtest` vrai, écriture vraie | `depthTest` vrai, `depthWrite` vrai : `LESS`, écrit |
| `depthtest` vrai, écriture fausse | `LESS`, non écrit |
| `depthtest` faux : état hérité | non testé (aucun appel des éditeurs, §1.2) |
| mélange si alpha < 1, fonction héritée (`blendFuncAuto` de `FacadeHandOff`, rendue par la restitution) ; **un dessin d'alpha 1 avant le premier dessin translucide de la frame hérite le mélange allumé et sort à 30 %** (§4) | `ALPHA` (`SRC_ALPHA, ONE_MINUS_SRC_ALPHA`) si alpha < 1, opaque sinon : l'état hérité n'est pas imité, les portages donnent un alpha sous 1 |
| `drawLine` : `GL_LINES`, 1 px | `Topology.LINES`, 1 px |
| culling, mode de polygone, décalage : hérités | aucun culling, polygones pleins, pas de décalage |
| projection [-1, 1] de la pile de la façade, caméra de `bridgeToFacade` | projection de la vue convertie une fois (`ClipSpace.zeroToOne`), caméra de la vue |
| sommets du client, à chaque dessin | anneau de la frame (`Frame.transientVertices`) |
| `simple3D` : `P · V · M · position`, couleur uniforme | `shapeNative` : même produit dans le même ordre, couleur en constante poussée |

**La portée.** `Ege3DSceneWidget.onDraw` ouvre une portée autour d'`onDrawScene()` : son `ShapeRenderer` (un par widget, libéré à la
destruction) commencé sur la passe de la vue, avec `view.projection()` et `view.camera().getConvertionMatrix()`
(`ViewShapes.open(pass, view)`, refermée après). Une instance de `ViewShapes` ne tient rien : elle dessine dans la portée ouverte ;
hors d'une portée elle ne dessine rien, avec un avertissement (comme `ShapeRenderer` sans passe). La portée donne aussi la vue
(`ViewShapes.view()`) aux étiquettes (§2.3). Dans les éditeurs, le changement se réduit, par fichier, au type du champ et à sa
création (`ResourceColored3DObject.create()` → `ViewShapes.create()`) : **les 41 et 56 appels restent tels quels**.

**La géométrie** des formes (sphère, capsule, cône, cylindres, cube en traits, carré, triangles et leurs décalages, dont le
(0, 0, 0,1) de `drawTriangles`) passe de gale à ege, **copiée telle quelle** dans une classe sans GPU (`ShapeGeometry`) ; un test
compare ses sommets, bit pour bit, à ceux que fait `ResourceColored3DObject` tant que celui-ci existe (R4.6b). Le décalage horizontal
de `drawTriangles` et les traits en paires des guides de symétrie (65 points : 32 segments, un trou sur deux) sont des bizarreries
d'aujourd'hui : **gardées** (Q-R4-23), signalées aux éditeurs.

**Pixels attendus.** Couverture identique (seule la ligne `z` de la projection change avec `ClipSpace.zeroToOne` : `x`, `y` et `w`
sont les mêmes produits) ; couleur identique ; mélange identique si la sonde confirme que la fonction héritée est toujours
`SRC_ALPHA, ONE_MINUS_SRC_ALPHA`. **Profondeur** : les dessins des éditeurs et le terrain passent tous deux en [0, 1] ; là où un dessin
est à un arrondi près de la surface du terrain (ligne d'eau, disques et damiers posés sur le sol, cylindres qui le traversent),
le côté que prend un pixel peut changer : la classe *contact* (§3.4), à mesurer. Ce n'est pas un défaut nouveau : c'est l'égalité
de profondeur qu'aucun des deux chemins ne départage de façon stable.

### 2.2 Le plan d'eau et le terrain texturé de ZK

`WaterPlane` (eMapRender) passe à `ViewShapes` (un champ, un type). Dans le même sous-lot, ZK prend pour son terrain texturé le
constructeur à quatre `Uri` (`basicTextured` hérité et `basicTexturedNative`, comme `MapSceneBuilder:452` pour eMF) : l'eau et le
terrain sont alors dans la même convention dans les deux éditeurs. Le constructeur à deux `Uri` (« façade seule ») n'a plus
d'appelant ; il part avec les replis (R4.6g). Les 6 px de contact d'eMF acceptés le 2026-12-05 se reclassent : la ligne d'eau des deux
éditeurs est mesurée contre les références de R4.6a, classe *contact*.

### 2.3 Les étiquettes 3D (`BillboardText3D`)

`invertCameraRotation(OpenGL.getCameraMatrix())` lit la caméra de la portée (`ViewShapes.view()`), la même matrice que
`bridgeToFacade` posait ; `text.drawMatrix(modèle, true)` devient `text.drawMatrix(view.projection(), caméra, modèle, true)` ; le fond
passe par `ViewShapes` (`draw(…, false, true)`). 0 px attendu, la profondeur du texte mise à part : `ewol.text.depth` teste `LESS` et
écrit ; les quadrilatères des glyphes se recouvrent aux jointures et le second échoue (auto-occultation, mesurée en R4.2e : 11 px sous
GL, l'essentiel des 68 niveaux d'écart sous Vulkan), et avec des effets la passe de l'ombre écrit la profondeur que le contour et le
texte échouent ensuite. Q-R4-20 propose `LEQUAL` sans écriture, comme le texte 2D d'ewol (sans profondeur) mais testé contre la scène :
l'étiquette reste cachée par le relief devant elle, ne se cache plus elle-même, et n'occulte plus ce qui est dessiné après elle (les
étiquettes sont dessinées en dernier). Ce changement est un commit à part d'ewol, avec ses images.

### 2.4 `ToolMapHeight.blendFuncAuto`

Retiré : `ShapeRenderer` pose son mélange lui-même. Il agissait (§7 « R4.6b : corrections ») : le damier, premier dessin de la frame, hérite du mélange allumé et le shader écrit l'alpha 0,3 ; le portage donne aux couleurs du damier un alpha sous 1 (§4).

### 2.5 ewol et le bloc de la façade d'ege

Quand plus aucun éditeur ne dessine par la façade dans `onDrawScene` :

- ege : `Ege3DSceneWidget.onDraw` perd son bloc de la façade (`push`, projection, viewport, test de profondeur, `pop`) et
  `implements DrawsThroughFacade` ; `pass.begin()` est appelé **sous tous les backends** avant `onDrawScene` (aujourd'hui sous la
  façade seule) : les formes et le texte des étiquettes y trouvent la passe de la vue commencée, sa profondeur effacée ; sous Vulkan,
  seule une vue où rien d'autre n'est dessiné change (elle s'efface), à vérifier sur `widget` et `widgetoff` ; la portée de §2.1
  reste.
- ewol : `FacadeHandOff`, `DrawsThroughFacade`, le paramètre `facade` de `Widget.drawInClip` et ses appels de `ScrollableWidget`,
  `CompositingText.drawMatrix(Matrix4f, boolean)` et son abstrait de `TextBase` supprimés ; les tests (`FacadeHandOffTest`,
  `ForeignDrawWidget`, `UiFrameTest`) supprimés ou portés ; la scène `billboard_text` passe à `drawMatrix(P, V, modèle, profondeur)`
  avec les mêmes matrices (0 px) et devient jouable sous Vulkan. ewol finit à **0 / 0 / 0 / 0**.
- Ordre de build : ege retire son `implements` **avant** qu'ewol supprime l'interface (deux commits, ege d'abord, puis ewol).

### 2.6 Les replis d'ege et d'eMapRender

Les replis de la façade sont des **dessins de secours** : un composant dont le programme, la palette ou le maillage n'est pas encore
prêt pour l'API, le ciel sans programme natif, les entités qui projettent leur ombre quand le programme de profondeur natif manque.
Dans le jeu, la sonde de `CaptureRun` compte **0 dessin de repli** dans les 40 premières frames des 9 scènes (R4.2h). Pour les
éditeurs, la sonde de R4.6a mesure la même chose (première frame comprise, et pendant une session scriptée : placer un objet, changer
de mode, recharger le terrain texturé). Si elle dit 0 :

- **supprimés** dans ege : les chemins `renderThroughFacade` des `ComponentRender*`, `drawThroughFacade`, `flushFacadeFlags`,
  `facadeUsable`, `FacadeDepth`, `TransformRender`, `LightRender`, `ShadowRender`, `MaterialRender*`, `PartRenderInterface` (ce qui ne
  sert qu'aux replis), les textures de la façade de `ComponentTexture(s)`, `ShaderAssembler.program`, le repli d'`EngineSkybox`,
  les lanceurs d'ombre de la façade (`beginFacadeDraws`, `renderFacadeCasterDepth`, `FacadeMesh`, `CallerState`, `GlInterop.glName`
  de la carte d'ombre, `ShadowCaster.renderShadowDepth()` et `drawsThroughRenderApi()`, avec les implémentations vides d'ege,
  eMapRender et dementia), `Environement.bridgeToFacade`, `SceneView.fromFacade`, le viewport de la façade d'`EnginePostProcess:221`,
  les programmes hérités qui ne servaient qu'aux replis (`skybox`, `wireColor`, à vérifier par leurs usages) ;
- **supprimés** dans eMapRender : le repli du terrain, le chemin de la façade de `ComponentRenderMeshTextured` et son constructeur à
  deux `Uri`, `ComponentTerrainGeometry.bindForRendering` ;
- **ce qui le remplace** : rien. Un composant que l'API ne peut pas encore dessiner **n'est pas dessiné cette frame-là**, avec un
  avertissement unique par composant (le comportement de Vulkan aujourd'hui) ; un ege construit sans ses shaders natifs n'a plus de
  3D (Q-R4-25 : il les exige, comme ewol par Q-R4-18) ;
- **supprimées** dans loader3d : les méthodes de dessin de la façade de `ResourceStaticMesh` ;
- dementia : `CaptureRun` perd sa sonde des replis (`FacadeDepth`), qui n'a plus rien à compter.

Si la sonde dit autre chose que 0 (un repli pris à la première frame d'un objet placé, par exemple), le cas est rangé avant la
suppression : envoi plus tôt (à la création du composant), ou une frame sans l'objet, montrée et acceptée.

### 2.7 `ResourceVirtualArrayObject`, `RenderMode`, `ShaderType`, `FrameCapture`

- `ResourceVirtualArrayObject` (518 lignes) est **deux choses** : les flux `GpuBuffer` et `drawInfo()` de l'API (ege, eMapRender,
  dementia, loader3d s'en servent) et une moitié de la façade (`bindForRendering:149`, `render*:397-408`, `getGLID`, le
  `GlInterop.FacadeVertexArray`). La moitié de la façade part ; la classe reste (Q-R4-27 : nom gardé), et sort des motifs cachés.
- `OpenGL.RenderMode` → `render.Topology` (loader3d 4 fichiers, eMapRender `ComponentTerrainGeometry`, ege `WireframeRenderer` et
  `EngineSkybox`) ; `OpenGL.ShaderType` → `render.shader.ShaderStage` (`ShaderText`, `ShaderIncludes`,
  `ShaderAssembler`) : les jumeaux existent, ce sont des changements d'import et de constantes.
- `backend3d.FrameCapture` → `render` (le chemin de la frame seul ; le chemin sans frame, `FrameCapture.java:86` par
  `OpenGL.readPixels`, part) ; dementia `CaptureRun` change d'import.

### 2.8 La fin de la façade dans gale

**Supprimés** : `backend3d/OpenGL.java`, `FacadeMode`, `VertexArray`, `ColorBuffer`, `FramebufferAttachment`, `ProgramStatus`, les
doublons de `backend3d` (`BlendFactor`, `CompareFunc`, `PolygonMode`, `PixelRect`, `TextureFormat`) ; dans `resource` :
`ResourceColored3DObject`, `ResourceProgram`, `ResourceShader`, `ResourceTexture`, `ResourceVirtualBufferObject`, la moitié de la
façade de `ResourceTexture2`, `ResourceTextureCubeMap` et `ResourceVirtualArrayObject`, les chemins `GlInterop` de `DeviceObjects` ;
dans `render.gl` : `GlInterop`, `GlFacadeVertexArray`, `GlFacadeDefaults` ; les exemples `test/sample1` et `test/sample2` de
`src/main` (Q-R4-22) ; le programme `simple3D`.

**Déplacé dans `render.gl`** (paquet, non public) : ce que le backend GL suit et écrit, `GlState`, `Flag`, `StateFlag`, les valeurs
GL des enums (`BlendFactor`, `CompareFunc`, `PolygonMode`) traduites depuis les enums neutres de `render` ; le paquet `backend3d`
disparaît.

**La restitution disparaît** : `restoreForFacade`, `isApiTouched`, `handBacks`, l'instantané de l'état de la façade dans
`GlStateCache`, `GlRenderPass.handBack` (`:557`), l'appel de `GlFrame.java:146`, l'entrée de `OpenGL.handBack` ; les appels GL bruts
qui supposaient une entrée de la façade (`ResourceProgram`, `unbindBuffer`, `texImage2D`) partent avec leurs classes. La question
« restitution paresseuse ou immédiate » n'a plus d'objet : la restitution immédiate reste telle quelle jusqu'à ce commit
(Q-R4-26).

**`GaleContext`** : plus de `threadHasContext`, `resetFlagState`, `lock` / `unLock` de la façade, `usesFacade`, `flushFacade` ;
l'effacement « l'application ne tourne pas » (`:665-669`) passe par une frame de l'API effacée, ou part si la sonde montre qu'il ne
présente rien. Les tests de gale qui vérifient que l'API rend son état à la façade (`GlDeviceSmoke` en partie, `FacadeModeTest`,
`FacadeApplication`, `HeadlessFacadeTest`, `FacadeBufferUpdateTest`, les cellules façade de `RenderApiCheck`) partent ; `GlFlagsTest`
et `GlStateTest` suivent `GlState` dans `render.gl`.

**`LegacyReflection` n'est pas la façade** : elle fait dessiner par l'API, sous GL, les programmes en dialecte hérité. Elle reste
tant qu'un tel programme est dessiné (`terrainFlat`, `wireframeOverlay`, `basicPalette`, `basicTextured` des éditeurs) ; R4.6i
(Q-R4-21) leur donne des jumeaux natifs. Elle ne part pas avec eux : des appelants vivants restent (cherchés dans tous les dépôts,
2026-12-09), **tous des références et des essais, aucune application** :
- gale `RenderApiCheck.ApiGrid` (les programmes hérités de `data/apicheck`, la référence GL du mode API de `render-api-check.sh`, que
  les jumeaux natifs doivent égaler au pixel) ;
- gale `GlDeviceSmoke` (« legacy program », `simple3D` des ressources de test) et `VkPipelineChecks` (le refus d'un programme hérité
  par Vulkan) ;
- ege `SceneCheckScene.Program` (le mode hérité de `scene-check.sh` : `sceneCheck/data` des ressources de test et `wireColor` d'ege).
La supprimer demande donc de supprimer d'abord ces modes hérités (leurs références, `simple3D` et `wireColor` hérités) : un lot à
part, qui n'est pas celui-ci.

### 2.9 `org.lwjgl` dans le backend GL seulement

Avec `backend3d` et les ressources héritées partis, `org.lwjgl` ne reste que dans `render.gl` (et le canevas GL de la fenêtre AWT,
que `render.gl` fournit, `RenderApiLwjglRatchetTest`). Le cliquet de gale s'étend à **toute la source de gale hors de `render.gl`**,
plafond 0. Les cliquets LWJGL des autres dépôts (listes vides) restent.

### 2.10 Vulkan et SDL pour les éditeurs

- **AWT et Vulkan** : impossible aujourd'hui (`AwtWindowProvider.supports(VULKAN)` faux ; il faudrait JAWT par FFM, lot que
  `RENDER_VULKAN.md` réserve au cas où les éditeurs devraient quitter GL). D2 garde les éditeurs en AWT et GL.
- **SDL** : rien n'attache les éditeurs à AWT (`SDL_S1.md` §1.3 ; relevé ici : AWT pour les images seulement). `-Dgale.window=sdl`
  sous GL doit donner les mêmes images qu'AWT (prouvé pour ewol et dementia en S1.4, R4.2f, R4.2h).
- **Vulkan** : après R4.6h, ce qui manque aux éditeurs sous Vulkan est **les jumeaux natifs** de `terrainFlat`, `wireframeOverlay`
  et `basicPalette` (`basicTextured` a le sien), et une fenêtre : SDL ou `headless` (les captures). R4.6i (Q-R4-21 (a)) les fait et
  prouve les éditeurs sur lavapipe, sans fenêtre, comme `reference-images.sh compare --backend vulkan` ; **le défaut des éditeurs ne
  change pas** (AWT et GL) : le basculer est une décision de l'utilisatrice après essai, comme S1.6 pour le jeu.

### 2.11 Ce qui ne change pas

Le lancer de rayon des outils, les dialogues et panneaux (ewol), les exports (AWT, images), le format `.emap`, la logique des
outils, la duplication des lancers de rayon et le code mort signalés par `CLAUDE.md` d'eMF (hors des trois dessins morts de §1.2,
supprimés plutôt que portés).

## 3. Filets de pixels (avant le code)

### 3.1 Images de référence des éditeurs (R4.6a)

Dans **chaque** éditeur (ZK est une copie divergente d'eMF ; pas de dépendance entre eux) : `tools/editor-reference.sh` (`record`,
`compare`, `selftest`, puis `--window sdl` et `--backend vulkan` en R4.6i), sur le modèle de `ui-reference.sh` et
`reference-images.sh` : Xvfb à soi (`-displayfd`), llvmpipe vérifié, taille fixe (1280 × 800), **chaque scène dessinée deux fois et
les deux égales**, PNG commis, **compte exact** (`REF_FUZZ=0 REF_MAX_PIXELS=0`), deux régions comptées à part (`view` : la vue 3D ;
`ui` : le reste). Une application de test (`EditorReferenceApplication`, sources de test) construit une carte par le code (valeurs
fixes, aucune graine aléatoire : `ToolProcedural:207` tire `new Random()`), corps célestes non animés (`ApplScene:232` lit l'horloge
murale), caméra fixe, met chaque outil dans un état par ses méthodes (ou des événements de souris synthétiques à des positions fixes,
convertis en rayons par la vue comme aujourd'hui), laisse chauffer quelques frames, puis `captureWindow`.

Scènes d'eMF (≈ 10) : `flat` (terrain plat, grille, fil de fer, surcouche, soleil : la base sans dessin de la façade) ; `textured`
(terrain texturé et plan d'eau : la ligne d'eau) ; `water` (`ToolWater`) ; `height_brush` (bande, disques, cônes du pinceau) ;
`height_ramp` (damier, contours, poignées, étiquettes) ; `height_path` (segments épais, lignes de chute, cônes, étiquettes, contour) ;
`markers` (`ToolSpawnPoint`, `ToolFog`, `ToolObstacle`) ; `paint` (`ToolTexturePaint`) ; `objects` (maillages à palette, aperçu du
placement, survol et sélection : contour et surcouche additive) ; `guides` (normales et symétrie). ZK, les mêmes, plus `textured`
par son constructeur à deux `Uri` (la façade), `spots` (métal, géothermie : `ToolMetalMap`, `ToolMetalSpot`, `ToolGeoSpot`, les
dessins d'`ApplScene`) et `startbox`.

### 3.2 Le cliquet des éditeurs

`FacadeRatchetTest` d'eMF et de ZK passe à la méthode d'ewol, **quatre compteurs** : eMF **2 / 0 / 25 / 0**, ZK **2 / 0 / 35 / 0**.
Le compteur caché voit chaque mention de `ResourceColored3DObject` : il descend à chaque fichier porté.

### 3.3 La sonde (non commise)

Un correctif de scratch de gale, comme en R4.2 et R4.5 :

1. à chaque `OpenGL.drawArrays` / `drawElements`, l'**état GL appliqué** lu par `glGet` : test, fonction et écriture de profondeur,
   mélange et facteurs, culling, mode de polygone, décalage, viewport, scissor, largeur de trait, contrôle du clip ; regroupé par site
   d'appel des éditeurs. Attendu : test `LESS` partout, mélange `SRC_ALPHA, ONE_MINUS_SRC_ALPHA` quand il est allumé, aucun culling,
   polygones pleins, aucun décalage, aucun dessin non testé ; et **chaque dessin d'alpha 1 qui précède le premier dessin translucide de
   la frame**, par site d'appel (il hérite le mélange allumé et sort à 30 %, §4 « état hérité ») ;
2. par frame : entrées de la façade, restitutions (`handBacks`), dessins de repli d'ege (`FacadeDepth.draws()`), **depuis la
   première frame**, sur chaque scène et une session scriptée (placer un objet, sélectionner, changer de mode de rendu, de carte) ;
3. à chaque sous-lot, les mêmes comptes : ils descendent à 0 entrée de la façade dans les éditeurs après R4.6e.

### 3.4 Les classes de pixels attendues

- **Sous GL, 0 px**, sauf :
  - *contact* : pixels où un dessin des éditeurs et le terrain (ou l'eau) sont à un arrondi de profondeur près (§2.1) ; attendus sur
    la ligne d'eau (R4.6c), les damiers et disques posés sur le sol, les cylindres et remplissages qui traversent le relief (R4.6d,
    R4.6e). Preuve : une **ablation de scratch** qui rapproche ces dessins de la caméra d'un epsilon, avant et après : les deux images
    doivent alors être égales ; puis l'image de différence, montrée, et les références réenregistrées dans un commit à part après
    accord (Q-R4-19) ;
  - *profondeur du texte* : les étiquettes 3D (`height_ramp`, `height_path`, `billboard_text` d'ewol), seulement avec Q-R4-20 (a) ;
    `ui-shapes-check.sh` (qui exige aujourd'hui que la profondeur agisse sur l'étiquette : 11 px, auto-occultation comprise) reçoit
    un occulteur devant l'étiquette ;
  - *état hérité* : un état de la façade qu'un dessin n'a pas choisi (fonction de mélange, culling) ; l'écart est montré, pas imité.
    **Trouvé : le mélange hérité du damier** (§4, §7 « R4.6b : corrections »), qui change les pixels tant que sa couleur a l'alpha 1 ;
    décisions du 2026-12-08 (§6) : les damiers et les remplissages sont à 30 % partout par un alpha sous 1, les normales et les marqueurs
    opaques sont opaques partout (R4.6d : le premier point d'apparition de `markers`, 223 px) ;
  - *programme* (acceptée le 2026-12-08) : un programme hérité de la façade contre son jumeau natif (même lumière, autre code de shader) ;
    chaque occurrence mesurée et montrée (R4.6c : un pixel de ZK `textured`, `(751, 757)`) ;
- **Ailleurs** (ewol 24 scènes, ege 6, dementia 9, `scene-bench` 5) : **0 px**, chaque sous-lot ; les replis supprimés ne dessinent
  rien dans les images, prises après la montée en température.
- **Sous Vulkan** (R4.6i) : tolérances par région mesurées avec leur cause, comme R4.2i (arêtes, texte, mélange, 3D du banc).

## 4. Sous-lots

Chaque sous-lot fait un ou deux commits par dépôt, garde les builds verts, et laisse sous GL **toutes** les images à 0 px (§3.4) sauf
les classes nommées, montrées et approuvées (Q-R4-19). « Sonde » : §3.3. Cliquets : `OpenGL.` / `GlInterop.` / caché / appels.

| Lot | Dépôts, commits | Contenu | Prouvé par | En parallèle | Cliquets visés |
|---|---|---|---|---|---|
| **R4.6a** filets | eMF 2, ZK 2 (outil et application ; images), gale doc | §3.1, §3.2 sur le code d'avant ; sonde jouée, ses comptes dans les faits | deux dessins égaux par scène, deux `compare` à 0 px, `selftest` | eMF et ZK l'un avec l'autre | eMF 2 / 0 / 25 / 0, ZK 2 / 0 / 35 / 0 posés |
| **R4.6b** formes de la vue | ege 1 | `ShapeGeometry` (copie de la géométrie de gale), `ViewShapes` et sa portée autour d'`onDrawScene` (§2.1) ; rien ne l'utilise encore | test de géométrie bit pour bit contre `ResourceColored3DObject` ; tests sur le périphérique nul (pipelines par drapeaux, hors portée : rien, un avertissement) ; `scene-check` 0 px | après R4.6a | ege inchangé (32 / 1 / 72) |
| **R4.6c** eau et terrain texturé de ZK | eMapRender 1, ZK 1 | `WaterPlane` par `ViewShapes` ; ZK : constructeur à quatre `Uri` | eMF `textured`, `water` et ZK `textured` : classe *contact* seule ; le reste 0 px ; sonde | — | eMapRender 3 / 0 / 22 |
| **R4.6d** eMF | eMF 2 (code mort retiré ; portage) | `ApplScene`, `Ground`, 8 outils, `BillboardText3D` (portée, `drawMatrix(P, V, …)`), `blendFuncAuto` retiré, damiers à l'alpha sous 1 (règle de l'état hérité, ci-dessous) | images d'eMF : *contact* seule ; sonde : 0 entrée de la façade par frame ; suite d'eMF | R4.6e | eMF **0 / 0 / 0 / 0** |
| **R4.6e** ZK | ZK 2 | idem, plus `ToolStartBox`, `ToolMetalMap`, `ToolMetalSpot`, `ToolGeoSpot`, `drawMetalSpots`, `drawGeoSpots` | idem pour ZK | R4.6d | ZK **0 / 0 / 0 / 0** |
| **R4.6f** ewol et le bloc d'ege | ege 1, puis ewol 1 (+ 1 pour Q-R4-20) | §2.5 ; `SceneCheckApplication` d'ege sans la façade ; profondeur du texte (commit à part, images après accord) | ewol 24 scènes 0 px (sauf *profondeur du texte*), `billboard_text` aussi sous Vulkan ; `widget`, `widgetoff` 0 px ; éditeurs 0 px ; suites d'ewol et d'ege | R4.6g (fichiers distincts d'ege) | ewol **0 / 0 / 0 / 0** ; ege 26 / 1 / 70 |
| **R4.6g** replis | gale 1 (`ShaderText` prend `ShaderStage`, ajout seul), ege 1–2, eMapRender 1, dementia 1, loader3d 1 | §2.6, §2.7 (`Topology`, `ShaderStage`) ; ege exige ses shaders (Q-R4-25) | sonde : **0 dessin de repli** dans les éditeurs et le jeu avant la suppression ; toutes les images 0 px ; suites d'ege, d'eMapRender, de dementia ; `smoke.sh --lab`, `lab-smoke.sh` | R4.6f | ege **0 / 0 / 0**, eMapRender **0 / 0 / 0**, loader3d 0 / 0 / 10 |
| **R4.6h** fin de la façade | gale 2–3, dementia 1, loader3d, ege, eMapRender (imports restants) | §2.7 (`FrameCapture`), §2.8, §2.9 ; documentation (`RENDER_API.md`, `RENDER_BACKENDS.md`, `CLAUDE.md` et `PITFALLS.md` de gale, d'ewol, d'ege) | `render-api-check.sh` GL et Vulkan ; toutes les images 0 px ; suites de gale, ewol, ege, dementia, éditeurs ; jeu et éditeurs à l'exécution (Xvfb) | — | gale 0 / 0 ; tous les `FacadeRatchetTest` à 0 puis **supprimés** avec ce qu'ils comptent ; LWJGL de gale : tout hors `render.gl`, 0 |
| **R4.6i** éditeurs sous Vulkan et SDL (Q-R4-21) (**fait**, §7) | eMapRender 1 (jumeaux natifs), eMF 1, ZK 1 | natifs de `terrainFlat`, `wireframeOverlay`, `basicPalette` ; `editor-reference.sh --window sdl` et `--backend vulkan` | GL : 0 px (ablation hérité contre natif si un écart) ; SDL + GL : 0 px contre AWT ; Vulkan : 0 message de validation, tolérances mesurées, deux exécutions égales | R4.6h | — |

```
R4.6a ── R4.6b ── R4.6c ──┬── R4.6d ──┬── R4.6f ──┬── R4.6h
                          └── R4.6e ──┤           │
                                      └── R4.6g ──┤
                                                  └── R4.6i (après R4.6g ; les natifs peuvent se préparer dès R4.6c)
S1.7 : indépendant (Q-R4-24) ; S1 et R4.6h touchent tous deux GaleContext : rebase juste avant de pousser.
```

- **Règle de l'état hérité (R4.6d, R4.6e).** Les deux shaders de couleur écrivent l'alpha 0,3 (`io_color = vec4(in_colors.xyz, 0.3)`). Un
  dessin d'alpha 1 de la façade qui précède le **premier dessin translucide de la frame** hérite du mélange que `FacadeHandOff.give`
  laisse allumé et sort à **30 %** ; tout dessin d'alpha 1 après un dessin translucide est opaque. `ViewShapes` ne reproduit pas l'état :
  un dessin d'alpha 1 est opaque. Donc, au portage : (a) **le damier de `ToolMapHeight.drawCheckerMesh`** (premier dessin de la façade de
  sa frame ; `rampColorA`, `rampColorB` et les couleurs des damiers du polygone et du chemin) reçoit un **alpha sous 1** (par exemple
  0,99 : le shader force 0,3, les pixels restent les mêmes ; le contrôle `inherit_alpha_first` de `view-shapes-check.sh` : 0 px) ; (b) la
  **sonde** (§3.3) rapporte **chaque dessin d'alpha 1 avant le premier dessin translucide de la frame**, par site d'appel : ceux-là sont
  à 30 % aujourd'hui et sortiraient à 100 % ; chacun reçoit un alpha sous 1 (pixels identiques) ou est montré et approuvé (Q-R4-19).
- **R4.6c avant R4.6d et R4.6e** : l'eau et le terrain texturé changent de convention ensemble, sinon la ligne d'eau de ZK bouge deux
  fois.
- **R4.6d et R4.6e en parallèle** : dépôts distincts, chacun mesuré sur ses propres références.
- **R4.6f après R4.6d et R4.6e** : le bloc de la façade d'`Ege3DSceneWidget` donne aux éditeurs leur projection tant qu'ils dessinent
  par elle.
- **R4.6g après R4.6c** (le chemin de la façade de ZK était un vrai dessin, non un repli) et après la sonde des replis ; en parallèle
  avec R4.6f (fichiers distincts d'ege), rebase avant de pousser.
- **R4.6h après R4.6f et R4.6g** : plus personne hors de gale ne nomme la façade ; c'est le seul sous-lot qui supprime dans gale.
- **Coordination** (comme `RENDER_R4_EWOL.md` §5) : clones de scratch à `origin/develop`, jamais les copies partagées ; `git pull
  --rebase`, jamais de `push --force`, push avec le `core.sshcommand` du dépôt ; installation dans `~/.m2` depuis l'arbre poussé, dans
  l'ordre du build (gale, ewol, ege, loader3d, eMapRender, dementia, éditeurs) ; tests par `lourd`, un test ciblé pendant le travail,
  la suite une fois à la fin du sous-lot.

## 5. Risques

- **Contact plus large que prévu.** Les damiers de `ToolMapHeight` et les disques de `ToolTexturePaint` sont presque coplanaires au
  terrain (décalage horizontal seulement) et testés `LESS` : leur motif de pixels départagés peut changer sur toute leur surface, non
  sur quelques pixels comme la ligne d'eau. L'ablation (§3.4) dit si c'est une égalité de profondeur ; si l'aspect change à l'œil, un
  décalage vers la caméra est une **correction** à proposer à part (Q-R4-23 : pas dans le portage).
- **État hérité.** La fonction de mélange que `ResourceColored3DObject` ne pose pas, le culling d'une texture RGB
  (`ResourceTexture2.bindForRendering`), le décalage de polygone des lanceurs de la façade (`ShadowMapResources:210-211`, rendu par
  `endDepthPass`) : la sonde dit avant les images si un dessin des éditeurs en dépend.
- **Volume par frame** (mesuré en R4.6b, §7 « R4.6b : corrections » : 58 Mio sur la plus grande carte, loin des 256 Mio). Les normales (un `drawLine` par tronçon, deux sommets par sommet du terrain) passent dans l'anneau de la frame
  (`GlDevice.RING_REGION_BYTES`, 4 Mio par région, agrandi quand il est plein) : mesurer le temps de frame et la taille de l'anneau
  avec les normales affichées sur la plus grande carte ; aujourd'hui le même volume part depuis la mémoire du client à chaque frame.
- **Une frame sans l'objet.** Supprimer les replis fait qu'un composant pas encore envoyé manque une frame ; dans le jeu, la sonde dit
  0 ; dans les éditeurs, R4.6a mesure (aperçu de placement, objet créé pendant un événement).
- **Build.** ege exigera `glslc` et `spirv-cross` (Q-R4-25) ; `init-maven-repo.sh` les exige déjà pour ege, ewol et dementia ; les
  éditeurs n'ont pas de build de shaders à eux ; les jumeaux natifs de R4.6i vont dans celui d'eMapRender (`pom.xml:87`, qui
  construit déjà `terrainNative` et `basicTexturedNative`).
- **Tests de gale et d'ege qui reposent sur la façade** (§1.1) : la moitié vérifie la restitution, qui disparaît ; l'autre (application
  de `scene-check`, scène `billboard_text`) doit être portée **avant** la suppression, sinon les filets eux-mêmes tombent.
- **Sessions concurrentes.** S1 (gale, `GaleContext`, fenêtres) et les corrections de R4.2i (dementia, ege) poussent pendant R4.6 :
  R4.6h est le seul sous-lot à gros diff dans gale ; rebase juste avant de pousser, cliquets recomptés après le rebase.
- **Le harnais d'éditeur perdu.** Les mesures de R4.3h et R4.4b ne sont pas rejouables ; R4.6a repart de zéro, ses images sont la
  seule base.
- **Équité et déterminisme** (`dementia/CLAUDE.md`) : rien des paquets de simulation, d'IA ou de télémétrie n'est touché ; les captures
  des éditeurs ne lisent pas l'horloge murale.

## 6. Questions

| # | Question | Options (recommandation d'abord) |
|---|---|---|
| Q-R4-19 | Les pixels des éditeurs peuvent-ils changer en R4.6, et lesquels ? | **(a) 0 px sous GL sauf classes nommées** (*contact*, *profondeur du texte* si Q-R4-20 (a), *état hérité* si la sonde en trouve), chacune prouvée (ablation, sonde), montrée, réenregistrée dans un commit à part après accord (règle de Q-R4-6). (b) 0 px strict : il faudrait garder la convention [-1, 1] pour les dessins des éditeurs dans l'API, une façade sous un autre nom. (c) réenregistrer après un coup d'œil : rien ne distingue alors une régression d'un contact. |
| Q-R4-20 | La profondeur du texte en 3D (`ewol.text.depth`) : `LESS` avec écriture aujourd'hui. | **(a) `LEQUAL` sans écriture** : plus d'auto-occultation aux jointures des glyphes ni d'effets qui s'occultent, l'étiquette reste cachée par le relief ; écart sous Vulkan ramené vers celui du texte sans profondeur (R4.2e : 2 niveaux) ; pixels des étiquettes changés, montrés, approuvés ; `ui-shapes-check.sh` refondé (un occulteur). (b) garder `LESS` avec écriture : 0 px, le défaut reste, la tolérance de 300 px / 70 niveaux sous Vulkan aussi. (c) un mode par appel : de l'API pour un seul usage. |
| Q-R4-21 | Les éditeurs sous Vulkan et SDL ? | **(a) rendus capables et prouvés, défaut inchangé** : jumeaux natifs des trois programmes hérités d'eMapRender, `editor-reference.sh --backend vulkan` sans fenêtre sur lavapipe et `--window sdl` sous GL à 0 px contre AWT ; AWT et GL restent le défaut (D2) jusqu'à un essai de l'utilisatrice. (b) GL seul : `LegacyReflection` reste dans gale pour eux, les éditeurs ne verront jamais Vulkan. (c) basculer leur défaut sur SDL et Vulkan dans R4.6 : sans essai à la main, et AWT et Vulkan n'existe pas. |
| Q-R4-22 | La façade : la supprimer, ou en garder un chemin de débogage GL ? | **(a) la supprimer** avec `GlInterop`, `backend3d`, les ressources héritées, la restitution et les exemples 1 et 2 ; ce dont `render.gl` a besoin y entre, non public ; le débogage GL passe par l'API (`render-api-check`, outils de trace GL externes). (b) un petit `GlDebug` dans `render.gl` (lecture de pixels, vidage d'état) pour le diagnostic : à faire seulement si un besoin se montre. (c) la garder dépréciée, cliquets à 0 : du code mort, LWJGL hors de `render.gl`, la restitution à chaque passe. |
| Q-R4-23 | Les dessins propres aux éditeurs : portés tels quels ou refaits ? | **(a) tels quels** : `ViewShapes` aux signatures et à la sémantique de `ResourceColored3DObject`, bizarreries comprises (décalage horizontal de `drawTriangles`, traits en paires des guides) ; seul le code mort est retiré ; corrections et refonte (regroupement des dessins, lancers de rayon dupliqués) après R4, chacune à part. (b) refaire maintenant une couche de surcouches par outil : pixels et comportement changent ensemble, un écart ne s'attribue plus. (c) appeler `ShapeRenderer` directement en générant la géométrie dans chaque outil : mêmes pixels que (a), une trentaine de fichiers réécrits à la main. |
| Q-R4-24 | R4.6 et S1.7 (bascule du jeu sur SDL) : quel ordre ? | **(a) indépendants** (comme Q-R4-13) : R4.6 se prouve sous AWT et GL, le défaut des éditeurs, et sous SDL et GL en R4.6i ; S1.7 ne touche que le jeu. (b) S1.7 d'abord : R4.6 attendrait un essai manuel du jeu dont il ne dépend pas. (c) R4.6 d'abord : bloquerait S1 sans raison. |
| Q-R4-25 | ege sans ses shaders natifs (`-Dexec.skip`) quand les replis sont partis ? | **(a) ege les exige** comme ewol (Q-R4-18) : ses exécutions `shader-check` et `shader-build` ne suivent plus `-Dexec.skip`, arrêt tôt avec le message de l'outil manquant. (b) sorties (SPIR-V, réflexion, GL) commises dans ege et un test qui les compare aux sources : build sans outils, sorties à tenir à jour. (c) garder le saut avec un avertissement : un ege sans 3D, découvert à l'exécution. |
| Q-R4-26 | La restitution d'ici la fin : paresseuse ou immédiate ? | **(a) immédiate jusqu'à R4.6h, puis supprimée** : la sonde de R4.6a et des sous-lots compte entrées et restitutions ; aucun essai de la restitution paresseuse (elle ne servirait que quelques jours). (b) adopter la paresseuse après l'avoir rejouée sur `scene-check` et les éditeurs, puis la supprimer en R4.6h : deux changements du même code pour ≈ 1 µs par restitution. |
| Q-R4-27 | `ResourceVirtualArrayObject`, une fois sa moitié de la façade partie ? | **(a) garder le nom**, le sortir des motifs cachés : aucun changement dans ege, eMapRender, dementia, loader3d. (b) le renommer (`MeshStreams` par exemple) dans R4.6h : plus clair, cinq dépôts touchés dans le sous-lot le plus chargé ; possible plus tard. |


**Décisions (2026-12-08)** : Q-R4-19 à Q-R4-23 tranchées par l'utilisatrice, Q-R4-24 à Q-R4-27 dans le prolongement de ses choix précédents (Q-R4-13, Q-R4-18) :

- **Q-R4-19 : (a)** 0 px sous GL sauf les classes nommées (*contact*, *profondeur du texte*, *état hérité* tranché ci-dessous, *programme* acceptée le 2026-12-08), chacune mesurée et montrée avant tout réenregistrement.
- **Q-R4-20 : (a)** `ewol.text.depth` passe à `LEQUAL` sans écriture ; l'écart des étiquettes est montré avant d'être réenregistré.
- **Q-R4-21 : (a)** les éditeurs rendus capables sous SDL + GL et Vulkan, prouvés en headless (lavapipe) ; leur lancement par défaut reste AWT + GL.
- **Q-R4-22 : (a)** la façade est supprimée, avec `GlInterop` et la restitution ; pas de chemin de débogage GL.
- **Q-R4-23 : (a)** les dessins des éditeurs portés tels quels ; une refonte des éditeurs reste un projet à part.
- **Q-R4-24 : (a)** indépendant de S1.7.
- **Q-R4-25 : (a)** ege exige ses shaders natifs, comme ewol.
- **Q-R4-26 : (a)** restitution immédiate jusqu'à R4.6h, puis supprimée.
- **Q-R4-27 : (a)** `ResourceVirtualArrayObject` garde son nom et sort des motifs cachés.
- **Classe contact (2026-12-08)** : acceptée : le motif de z-fighting des formes qui coïncident avec le sol peut changer ; les scènes des éditeurs touchées sont réenregistrées en R4.6d/e, chacune mesurée et rangée dans la classe contact.
- **Damier et premières formes (2026-12-08) : 30 % partout, rendu explicite (alpha < 1).** Le damier de la rampe et les premières formes opaques d'une frame (remplissages du polygone, chemins) qui héritaient du mélange allumé, dessinées à 30 % parce que les shaders forcent l'alpha 0,3, sont à 30 % sur **toutes** les cartes, avec ou sans eau : leurs couleurs reçoivent un alpha sous 1 (0,99), `ViewShapes` les dessine translucides et le 0,3 du shader s'applique. Les références sans eau ne bougent pas. Une scène `height_ramp_water` garde le cas avec eau.
- **Transparence héritée, affinée (2026-12-08).** Le damier de la rampe et les remplissages et chemins des outils : 30 % partout (ci-dessus). **Les normales et les marqueurs opaques : opaques sur toutes les cartes** (conçus à l'alpha 1). Le relecteur de R4.6c l'a montré : l'état de mélange de la façade dépendait du contenu de la carte (les dessins translucides de la façade, l'eau, les guides de symétrie à l'alpha 0,6, les spots de ZK, éteignent le mélange en sortant, `FacadeHandOff.give` l'allume avec `SRC_ALPHA`) : tout dessin opaque avant le premier translucide était à 30 %. Avec `ViewShapes`, normales et marqueurs sont opaques ; les références des éditeurs qui les montraient à 30 % changent, sont mesurées, montrées (crops dans `~/.cache/claude-r46d-crops/`) et réenregistrées dans un commit à part qui cite cette décision. Scènes : `normals` sans guides, sans eau et `normals_water` avec eau, en plus de `height_ramp_water`.
- **Q-R4-20 appliquée (2026-12-08) : billboard_text 150 px accepté** (R4.6f : seule image qui bouge ; les 16 scènes d'eMF, les 18 de ZK, ege 6 et dementia 9 restent à 0 px, `mirrors` comprise).
- **Classe *programme* (2026-12-08)** : acceptée : un programme hérité de la façade contre son jumeau natif, chaque occurrence mesurée et montrée (R4.6c : le pixel `(751, 757)` de ZK `textured`). Nommée au §3.4.
- **Contour, poignées de la rampe et cônes du pinceau (2026-12-08) : 30 %, comme avant.** L'écart entre eMF et ZK est tranché par l'utilisatrice : les trois sont des aides d'outil, à 30 % sur toute carte (alpha 0,99, `InheritedBlend` dans eMF, `BLENDED_ALPHA` dans ZK). Seuls les points d'apparition, les marqueurs opaques et les normales sont opaques.
- **Aides d'outil sur cartes symétriques et marqueur de rampe au repos (2026-12-08) : 30 %, comme les autres aides (même règle que pour l'eau).** Avant le portage, toute forme d'outil d'une carte symétrique était opaque, par accident : les guides de symétrie (alpha 0,6, `SymmetryHelper`, dessinés les premiers par `onDrawScene`) éteignaient le mélange, comme le plan d'eau. Le « 30 % partout » s'applique donc aux **copies miroir** (arêtes du polygone, contour et poignées de la rampe, cônes du pinceau, dans tous les modes) et au **marqueur vert de la rampe au repos**, dans eMF et dans ZK, aux mêmes sites. Restent opaques : les points d'apparition, les marqueurs opaques, les normales.

## 7. Faits

Chaque sous-lot écrit ici ses commits, ses mesures et ses écarts, comme `RENDER_R4_EWOL.md` §10.

### R4.6a : les filets (2026-12-08)

Sur le code d'avant (develop : gale `ab6c32d`, ewol `4031ba0`, ege `059b88c`, eMapRender `89fa552`, loader3d `b1ee10d`, eMapFactory
`01e9052`, eMapFactoryZeroK `4c3163d`, dementia `9f6f685d`), dans des clones de scratch et un dépôt Maven privé, jamais dans `~/.m2`.
Aucun fichier de `src/main` des éditeurs touché : le harnais, les scènes, les images et le cliquet sont des sources de test.

**Commits.**

| Dépôt | Commits |
|---|---|
| eMapFactory | `578d125` `[TEST] Add the reference images tool of the editor` (`tools/editor-reference.sh`, `EditorReferenceApplication`, `EditorReferenceScenes`, `logback.xml`, le maillage `tower.emf`, `CLAUDE.md`) ; `3281d60` `[TEST] Record the reference images of the editor` (12 images, `regions.txt`) ; `7b55fae` `[TEST] Count the hidden legacy uses and the draw calls in the facade ratchet of the editor` |
| eMapFactoryZeroK | `b5dac45`, `e53c358` (14 images), `e29ee8f`, les mêmes messages |
| gale | ce texte |

**Images des éditeurs** (`tools/editor-reference/*.png`, fenêtre de 1280 × 800, la vue 3D en `0 62 956 738` à partir du coin haut gauche,
le reste est l'interface ; llvmpipe, un Xvfb à soi par `-displayfd`, jamais `:99` ni `:101`, vérifié par `ss -xlp` ; pas de session D-Bus
ni de méthode de saisie, `XDG_RUNTIME_DIR` vide, `LC_ALL`, le fuseau et l'échelle fixés, `JAVA_TOOL_OPTIONS` vidé, `-Xmx1g`, un dossier
utilisateur vide par scène, nettoyage sur échec). L'application de test est l'éditeur lui-même (`MainWindows`, sa scène, ses outils,
leurs panneaux) : la carte est faite par le code (48 × 48, deux collines et une ondulation en `StrictMath`, quatre couches de
texture : herbe, pierre par altitude, pente, chemin peint), la caméra posée par ses champs, le thème clair, les animations coupées, le
soleil non animé, l'horloge murale n'atteint aucune image ; les outils sont mis en état par les mêmes événements que la souris envoie
(clics, appuis, survols posés par projection d'un point du monde, aller-retour vérifié par un rayon à 0,05 près), sauf les repères
(`MarkerEntity` insérés directement) et les champs privés qu'aucun événement n'atteint (réflexion : `brushMode`, `selectedSpot`, …).
Chaque scène est dessinée **deux fois** dans un même lancement (à trois frames d'écart) et les deux images doivent être égales ;
`record` la fait en plus dans deux lancements : quatre dessins égaux. La différence est comptée à part dans la vue et hors de la vue
(`regions.txt`), 0 px dans chacune ; la position de la vue est vérifiée.

- **eMapFactory, 12 scènes** : `flat`, `textured` (le mode texture et l'eau), `water` (l'outil eau : ligne, sphère, plan d'eau),
  `height_brush` (cônes, cylindre et disques du pinceau), `height_ramp` (damier, contour, poignées, repère, étiquettes de pente),
  `height_polygon` (zone polygonale, damier, segments épais, lignes de chute, cônes), `height_path` (chemin fermé, sommet
  sélectionné, étiquettes), `markers` (points d'apparition, obstacles, brouillard : plaque, couche, grille, poignées, un repère
  sélectionné et un survolé), `paint` (carrés du pinceau et disques d'altitude), `objects` (aperçu, trois objets posés, sélection
  et survol), `guides` (normales en filaire et symétrie), `welcome` (la fenêtre d'accueil sur la 3D floutée). Le plan en listait
  environ dix ; `height_polygon` et `welcome` sont ajoutées.
- **eMapFactoryZeroK, 14 scènes** : les 12 d'eMF (`textured` passe par le composant à deux `Uri` de la façade), plus `spots` (spots de
  métal et géothermiques, la carte de métal, anneaux de sélection et de survol) et `startbox` (zones de départ remplies, contours
  épais, poignées).
- **Pas couverts** : les caméras de test (RTS, FPS, vue du dessus), l'export, la fenêtre d'accueil par ses boutons, les raccourcis
  clavier.

**Preuve.** Deux `compare` à **0 px** par éditeur, sur toutes les scènes : eMapFactory 12 / 12 deux fois, eMapFactoryZeroK 14 / 14 deux
fois (vue et interface à 0, `REF_FUZZ` 0). `record` : quatre dessins égaux sur chaque scène, les deux éditeurs sont déterministes.
Autres filets, relancés sur les mêmes clones avant d'écrire : ewol `ui-reference.sh compare` **24 / 24** à 0 px ; ege `scene-check.sh
compare` **6 / 6** à 0 px (plus le contrôle existant « widgetoff contre widget » : 137 px pour 150 permis) ; dementia
`reference-images.sh compare` avec `REF_FUZZ=0 REF_MAX_PIXELS=0` **9 / 9** à 0 px (le défaut du script tolère 2 % et 100 px : ce lot
demande 0). Le `scene-bench` de dementia n'a pas été relancé (aucun fichier touché). Les suites propres des éditeurs : eMapFactory 51 tests, eMapFactoryZeroK 42 tests (`mvn -o test`, une fois chacun), 0 échec, 0 erreur.
Le correctif GLSL d'ege (`csm_view.glsl`, `csm.glsl`) n'était pas encore sur `develop` à l'enregistrement (gale, ege, ewol, eMapRender, les deux
éditeurs : 0 commit de plus que les clones). Il est arrivé ensuite (ege `ef5777d`, dementia `e5819954`) : ege reconstruit et réinstallé dans le
dépôt privé, puis les 12 + 14 scènes des éditeurs, ege 6 / 6 et dementia 9 / 9 relancés, **tous à 0 px** : le correctif ne bouge aucune des images.

**Cliquets à quatre compteurs** (`FacadeRatchetTest`, la méthode d'ewol : commentaires, chaînes et imports retirés ; le caché =
imports de `gale.backend3d`, mentions de `ResourceProgram`, `ResourceVirtualArrayObject`, `VertexArray`, `ResourceColored3DObject`,
accès aux programmes par nom ; les appels de dessin = `bindForRendering`, `unBindForRendering`, `renderArrays`, `getRendererId`) :

| Dépôt | `OpenGL.` | `GlInterop.` | caché | appels de dessin |
|---|---|---|---|---|
| eMapFactory | 2 | 0 | **25** | **0** |
| eMapFactoryZeroK | 2 | 0 | **35** | **0** |

Les plafonds sont les comptes exacts (7 tests par éditeur, verts) et retrouvent ceux de §1.1 ; le quatrième compteur vaut 0 : les
éditeurs n'ont aucun appel de dessin sur un champ d'une ressource de gale.

**La sonde** (non commise ; les sources sont dans le scratch de la session). Un correctif de gale : une classe `FacadeProbe` et trois
crochets, dans `FacadeMode.check` et `callsGl` (les entrées de la façade), avant chacun des trois `glDrawArrays` / `glDrawElements` de
`OpenGL` (l'état appliqué lu par `glGet` : test, fonction et écriture de profondeur, mélange et ses quatre facteurs, culling, sens des
faces, mode de polygone, décalage, ciseau, viewport, largeur de trait, origine et mode de profondeur du contrôle du clip,
framebuffer de dessin, masque de couleur ; regroupé par méthode appelante hors de gale, par `StackWalker`) et dans
`GlDevice.frameEnded` (par frame : entrées, dessins, restitutions par `GlStateCache.handBackCount()`, dessins de repli d'ege par
`FacadeDepth.draws()` lu par réflexion). Une application de sonde (`ProbeApplication`, la même que l'application des images, sans
image, 43 frames) joue **chaque scène** et une **session** de 47 frames (mode texture ; un objet aperçu puis deux posés, un sélectionné ;
la vue des normales en filaire puis la vue finale, chacune avec rechargement du terrain ; la carte refaite ; les outils eau puis
hauteur) ; `-Dgale.probe=FICHIER` avec les classes de gale corrigées en tête du chemin de classes. Comptée depuis la première frame.

- **État appliqué** (eMF 24 sites d'appel atteints, ZK 31) : **un seul état** hors deux bits, dans les deux éditeurs : test de profondeur
  allumé, fonction `LESS` (0x201), écriture coupée (`false, true`) ou allumée (les dessins figés à `true, true`, les damiers, les
  poignées, les cônes), mélange `SRC_ALPHA, ONE_MINUS_SRC_ALPHA` aux quatre facteurs, allumé pour les dessins translucides et éteint
  pour les opaques, culling éteint (mode `BACK`, face avant `CCW`), polygones pleins, aucun décalage, aucun ciseau, viewport `0,0,956,738` (la
  taille de la vue), largeur de trait 1, masque de couleur plein, framebuffer 0, contrôle du clip `LOWER_LEFT` / `NEGATIVE_ONE_TO_ONE`
  (la profondeur [-1, 1] de la façade). **Aucun dessin non testé, aucun culling, aucun décalage, aucune fonction de mélange autre que celle
  attendue** (§3.3 : attendu confirmé) : pas de classe *état hérité*. Un écart au plan : `ToolMapHeight.drawCheckerMesh` (le damier de la
  rampe, du polygone et du chemin) est dessiné **mélange allumé** et écriture de profondeur allumée : il n'est pas opaque comme §2.4
  l'écrivait. La fonction de mélange est quand même la bonne. (Corrigé en R4.6b : ce mélange hérité fait que le damier est dessiné à 30 %
  par le shader, §7 « R4.6b : corrections » ; ce paragraphe disait la translucidité du damier celle de sa couleur, ce qui est faux.)
- **Dessins de repli : 0.** `FacadeDepth.draws()` reste à 0 dans toutes les scènes et la session des deux éditeurs, **première frame
  comprise** : la condition de §2.6 est remplie pour les éditeurs (les replis d'ege et d'eMapRender sont supprimables, sous réserve du
  dessin du terrain texturé de ZK, ci-dessous).
- **Restitutions** (`handBacks`) : 3 à chaque frame, dès la première (6 à la première frame de `welcome` ; 4 à 7 aux frames où le script
  change l'interface, dans `height_ramp`, `height_path`, `objects` et la session).
- **Entrées de la façade** par frame, première frame ensuite régime établi : eMF 226 à 618 puis 26 (`flat`, `welcome`) à 651
  (`height_polygon`) ; ZK 247 à 639 puis 26 à 1 126 (`spots`). Dessins de la façade par frame (du plus petit au plus grand compte) : `flat` et `welcome` **0**,
  `textured` 1 (eMF, le plan d'eau) ou 2 (ZK), `guides` 2, `water` 1 à 3, `paint` 0 à 3, `height_ramp` 0 à 7, `height_path` 0 à 21,
  `height_brush` 0 à 29, `height_polygon` 0 à 32, `markers` 20 à 23, `startbox` 15, `spots` 10 à 60 (ZK). Au total sur les scènes et la session : eMF 4 810
  dessins et ZK 7 799, tous par `ResourceColored3DObject`, `WaterPlane.draw` et, **dans ZK seulement, `ResourceStaticMesh.renderArrays` :
  un dessin par frame du terrain texturé (`textured`, la session)**. Ce dernier n'est pas un repli d'ege (le compteur est à 0) : c'est le
  chemin à deux `Uri` de `ComponentRenderMeshTextured`, que R4.6c porte.
- `welcome` (la fenêtre d'accueil sur la 3D floutée) ne dessine **rien** par la façade : le flou est ewol, déjà sur l'API.

**Écarts et limites.**
- `FrameCapture` est dans `org.atriasoft.gale.backend3d` : le harnais l'importe (comme `CaptureRun` de dementia) ; R4.6h change cet
  import avec la classe.
- Le harnais touche par réflexion les champs et méthodes privés de `MainWindows` (`scene`, `tools`, `selectTool`, `pendingStartupDialog`),
  de `ControlCameraMapEditor` (cible, distance, azimut, élévation, `updateCamera`) et de quelques outils (`brushMode`, `selectedMeshFile`,
  `selectedSpot`, …) : un renommage de R4.6d ou R4.6e le fait échouer avec le nom manquant, il ne fausse pas les images.
- Les étiquettes (`height_ramp`, `height_path`) sont couvertes par les images, mais leur profondeur (Q-R4-20) est jugée par
  `billboard_text` d'ewol, comme au plan.

### R4.6b : les formes de la vue, `ViewShapes` (2026-12-08)

Sur `develop` (gale `54f4c97`, ewol `4031ba0`, ege `ef5777d` avant le lot, eMapRender `89fa552`, dementia `e5819954`, eMapFactory `7b55fae`,
eMapFactoryZeroK `e29ee8f`), dans des clones de scratch et un dépôt Maven privé. Aucun éditeur touché : rien n'utilise encore `ViewShapes`.

**Commits (ege).**

| Commit | Contenu |
|---|---|
| `d161b1b` `[FEAT] Add ShapeGeometry…` | `render/ShapeGeometry` (la géométrie de `ResourceColored3DObject`, copiée telle quelle), `ShapeGeometryTest` (sommets bit pour bit contre l'objet de la façade, 8 tests), `Colored3DObjectCapture` (l'objet sans contexte de gale : ses trois méthodes de dessin remplacées par un journal) |
| `975a1de` `[FEAT] Add ViewShapes…` | `render/ViewShapes`, la portée ouverte par `Ege3DSceneWidget.onDraw` autour d'`onDrawScene()`, `ViewShapesTest` (7 tests, périphérique nul) |
| `f08f349` `[TEST] Add the pixel check…` | `tools/view-shapes-check.sh` et son application (`scenecheck/ViewShapesCheck*`, `ShapePort`, `DepthGap`) |
| `2e7f1d7` `[DOC] Describe ViewShapes…` | `CLAUDE.md` d'ege |

**L'API** (`org.atriasoft.ege.render.ViewShapes`) : `create()`, `draw` (4 et 5 arguments), `drawLine`, `drawSphere`, `drawCapsule`, `drawCone`,
`drawCubeLine`, `drawCylinder` (6 et 8 arguments), `drawSquare`, `drawTriangle`, `drawTriangles` (4 et 5 arguments) : les signatures de
`ResourceColored3DObject`. La portée : `ViewShapes.open(ShapeRenderer, ViewPass, SceneView)` rend un `ViewShapes.Scope` (`AutoCloseable`) ;
`ViewShapes.view()` donne la vue de la portée ouverte (null dehors). Un écart au plan : `open` prend le `ShapeRenderer` du propriétaire de la vue
(le widget en garde un, libéré par `dispose`) au lieu de le chercher ailleurs ; une instance de `ViewShapes` ne tient toujours rien. Hors portée :
rien n'est dessiné, un avertissement (un de plus après une portée). Le projet de §2.1 est suivi : projection de la vue convertie une fois par
`ShapeRenderer.begin`, caméra `view.camera().getConvertionMatrix()` (celle de `bridgeToFacade`), `LESS`, écriture si `updateDepthBuffer`, mélange
`ALPHA` si l'alpha est sous 1, sans culling, plein, traits de 1 px. `depthtest` faux ne teste ni n'écrit (aucun appel des éditeurs).

**Preuve des pixels** (`tools/view-shapes-check.sh`, sous llvmpipe, Xvfb à soi par `-displayfd`). 24 cas (27 depuis « R4.6b : corrections »), un par forme et par façon dont les
éditeurs l'appellent (paramètres de leurs appels : cylindre debout du pinceau, cône pointe en l'air, plan d'eau à 0,3 sur le flanc d'une colline,
damier sur les hauteurs du terrain avec le relèvement de 0,05, traits au sol), dessinés par-dessus un terrain que l'API dessine (colline et mare de
support compact, le reste plat à 0 exactement), chaque cas par la façade et par `ViewShapes` à la manière d'`Ege3DSceneWidget.onDraw`, en quatre
variantes : *full* (terrain et formes), *nodepth* (les formes sans test de profondeur, même ordre), *only* (sans terrain), *lifted* (formes
rapprochées de la caméra de 0,01). Chaque variante est dessinée deux fois et les deux images sont égales.

- **nodepth : 0 px dans les 24 cas** (et dans les 24 de *only* sauf 3, ci-dessous) : couverture, couleur, mélange et ordre sont les mêmes ; la
  seule différence entre les deux chemins est le résultat du test de profondeur.
- **full : 14 cas à 0 px** : `lines`, `lines_translucent`, `water` (la ligne d'eau sur la colline), `water_placed`,
  `draw_unwritten_over_written`, `sphere`, `cylinder_brush`, `cylinder`, `cone`, `triangle`, `triangles_checker`, `triangles_checker_opaque`,
  `triangles_offset`, `draw4`. Les dessins réalistes des éditeurs (damier relevé de 0,05, cylindres du pinceau qui traversent la colline, plan
  d'eau qui coupe le relief) sont à 0 px.
- **full : 10 cas dans la classe *contact***, tous des appuis exacts ou des recouvrements de surfaces, **mesurés** : `lines_on_ground` 2 px (traits
  à y = 0 sur le sol plat), `cube_line` 9 (arêtes d'une boîte posée), `draw_written` 4, `sphere_buried` 6 (sphères translucides à demi dans le sol et
  sur la colline), `capsule` 1, `square` 6 (boîte dont la face de dessous est le sol), `triangles_coplanar` 195 (damier exactement sur les hauteurs, sans
  relèvement), `disc_coplanar` 497 (disque de hauteur nulle au niveau du sol plat), `session` 7 (le mélange de tout), `water_flat` 21 606 (un plan d'eau
  **exactement** au niveau du sol plat : la surface entière est à égalité). Écart maximal d'un canal : 179 niveaux (un pixel qui prend l'autre côté
  est une couleur entière à côté), 46 pour l'eau.
- **Preuve que c'est la profondeur** : pour chaque pixel qui diffère, `DepthGap` calcule sur le CPU, en double précision, les profondeurs de toutes les
  surfaces qui le couvrent (triangles du terrain et des formes, segments des traits) et l'écart le plus petit de deux d'entre elles : au plus **20,5
  niveaux** du tampon de 24 bits (les angles de la boîte en traits, où deux arêtes et le sol se rejoignent), 0 à 4,6 ailleurs, **aucun pixel sans
  deux surfaces** (`alone=0` ; la règle a changé : « R4.6b : corrections », qui remplace ces comptes). Le script exige 32 niveaux au plus et `nodepth` à 0. L'écart n'est pas toujours avec le terrain : les trois cas de
  *only* qui diffèrent (`sphere_buried` 12 px, `capsule` 1, `session` 1) sont la **bande de la sphère dessinée deux fois** (la première, de
  `lat0` sous le pôle, est le miroir de la suivante : deux triangles superposés à l'arrondi près, qui se départagent autrement dans les deux
  chemins, et la translucidité les rend visibles, 26 niveaux pour un alpha de 0,9). Bizarrerie de `ResourceColored3DObject`, gardée (Q-R4-23) et à
  signaler aux éditeurs.
- **L'ablation** (formes rapprochées de la caméra de 0,01, 55 niveaux de profondeur à 15 unités) : 0 px pour `cube_line`, `draw_written`, `square`,
  `triangles_coplanar`, `capsule` ; elle ne suffit pas pour les croisements du terrain (`water` 4 px, `sphere_buried` 2, `water_flat` 14, `session`
  4 : la ligne où la forme coupe le sol, dont les égalités changent de pixels avec le relèvement), ni pour les traits à angle rasant (`lines_on_ground`
  3), ni pour `disc_coplanar` (1). Ces restes sont les mêmes égalités, mesurées pixel par pixel par `DepthGap` plutôt que supprimées. Les crops
  (facade | `ViewShapes` | différences, 8 fois, autour des pixels) sont dans `~/.cache/claude-r46b-crops/` (une image par cas, plus les images de différence
  en taille réelle).
- **Aucune image à réenregistrer** : le lot ne touche aucun pixel des éditeurs. La classe *contact* est prouvée ici pour les dessins ; elle se
  reclassera sur les images des éditeurs en R4.6c à R4.6e.

**Vulkan** (lavapipe seule, sans fenêtre ni X, `-Dgale.debug=true` : couche de validation et sa synchronisation) : `tools/view-shapes-check.sh
vulkan` dessine les 24 cas par `ViewShapes`, **0 message de validation** de l'instance à sa destruction (`VkLayer_khronos_validation`).

**Filets inchangés à 0 px**, sur ege `2e7f1d7` installé dans le dépôt privé : eMapFactory `editor-reference.sh compare` **12 / 12**, eMapFactoryZeroK
**14 / 14** (vue et interface à 0), ewol `ui-reference.sh compare` **24 / 24**, ege `scene-check.sh compare` **6 / 6** (plus le contrôle
« widgetoff contre widget » : 137 px pour 150 permis, comme avant), dementia `reference-images.sh compare` avec `REF_FUZZ=0 REF_MAX_PIXELS=0` **9 / 9**.

**Cliquets** (`FacadeRatchetTest`, exacts) : ege **32 / 1 / 72** (`ViewShapes`, `ShapeGeometry` et la portée du widget ne nomment ni `OpenGL.`, ni
`GlInterop.`, ni `ResourceColored3DObject` dans `src/main` ; les tests, qui nomment l'objet pour le comparer, ne sont pas comptés) ; eMapFactory
2 / 0 / 25 / 0, eMapFactoryZeroK 2 / 0 / 35 / 0, ewol inchangés (7 tests chacun). Le cliquet d'ege n'a pas bougé.

**Suites** (une fois chacune, `lourd`, en arrière-plan) : ege **357 tests, 0 échec** (342 + 15 : `ShapeGeometryTest` 8, `ViewShapesTest` 7) ;
dementia **3 541 tests, 0 échec** (la première fois depuis le correctif de Mesa `5905da56` qui a mis à jour `ShaderResourcesTest`).

**Écarts et limites.**
- La portée est ouverte par le widget dès maintenant (sans effet : `ShapeRenderer.begin` ne fait que retenir la vue) ; sous Vulkan la passe n'a pas
  besoin de `pass.begin()` : le premier `encoder()` la commence (R4.6f le rendra explicite).
- `Colored3DObjectCapture` crée l'objet de la façade par `sun.reflect.ReflectionFactory` (le constructeur charge un programme par les ressources de gale,
  donc a besoin d'un contexte) : avertissement de compilation sur une API propriétaire, test seulement, supprimé avec `ResourceColored3DObject` (R4.6h).
- La caméra de la portée est lue à l'ouverture, après `env.render` (ce que `bridgeToFacade` posait au début du rendu) : même matrice tant qu'aucune
  portion de `onDrawScene` ne déplace la caméra.

### R4.6a : corrections (2026-12-08)

Corrections du relecteur de R4.6a, sur le **même code de rendu** : `src/main` et `pom.xml` des deux éditeurs intouchés depuis R4.6a (eMF
`01e9052`, ZK `4c3163d`), ege `ef5777d`, gale `54f4c97` (que des documents depuis `ab6c32d`), ewol `4031ba0`, eMapRender `89fa552`, loader3d
`b1ee10d`, etk `44ba6d9`, eFlora `81aa534`, dans des clones de scratch et un dépôt Maven privé. Les `ViewShapes` de R4.6b (ege `975a1de` et
suivants, qui touchent `Ege3DSceneWidget.onDrawScene`) n'y sont pas : les images sont prises avant elles.

| Dépôt | Commits |
|---|---|
| eMapFactory | `5c36ae2` script (grain périmé, jars, statut 4) ; `9fc5636` états vérifiés, soleil, scènes ; `7e4fbcd` images `height_brush`, `height_ramp`, `markers` ; `e2c3a4b` dossier de maillages relatif ; `2aeae42` image `objects` ; `cc50539` quatrième compteur ; `0441ee8` `CLAUDE.md` |
| eMapFactoryZeroK | `b3ddd9a`, `1b8513a`, `9533260` (+ `spots`), `f552d72`, `1ff7aad`, `52d46da`, `c8165e7`, les mêmes |

1. **L'image `objects` dépendait de l'endroit du dépôt.** Le panneau du placeur écrit son dossier de maillages dans son titre
   (`ToolObjectPlacer:112`), et ce dossier valait `user.home + "/mesh"` (`:33`), `user.home` étant un dossier sous `OUTDIR` : le chemin
   absolu de la session était dans l'image, et élargissait le panneau. Un `compare` d'un autre dépôt ou d'un autre `OUTDIR` pouvait échouer
   (contrôle négatif : l'ancien code, depuis un dépôt de longueur de chemin différente, `objects` **4 245 px** de différence en interface).
   La scène pose `setMeshDirectory("tools/editor-reference/no-mesh")` (relatif, le script se place dans le dossier de l'éditeur ; dossier
   absent) avant que le panneau soit construit, et le vérifie. Image `objects` seule réenregistrée, dans un commit à part, motif : défaut du
   harnais, pas un changement de rendu (la vue 3D est à 0 px, seule l'interface change). Preuve : `compare` de **12 / 12** (eMF) et **14 / 14**
   (ZK) à 0 px, depuis le clone de travail puis depuis un second clone à un autre chemin (`OUTDIR` différents), après les commits.
2. **Un build périmé pouvait passer.** `tools/editor-reference.sh` refuse (statut 2) tout `.java` de `src/main` ou `src/test` plus récent
   que la dernière classe de `target/classes` ou `target/test-classes` ; le classpath en cache est réécrit quand `MAVEN_ARGS`, le dépôt
   Maven local (`-Dmaven.repo.local` de `MAVEN_ARGS` / `MAVEN_OPTS`, ou `settings.xml`), `pom.xml` ou l'existence d'un jar change
   (`target/editor-reference-cp.sig`) ; chaque lancement liste les jars `org.atriasoft` (chemin, date, taille, empreinte) au début et dans
   `OUTDIR/jars.txt`. Éprouvé : un source touché fait échouer (statut 2), `MAVEN_ARGS` changé réécrit le classpath.
3. **Couverture que les scènes disaient et ne montraient pas.** Chaque scène a un `verify` appelé à chaque frame dès celle d'avant la
   première image : un champ posé par réflexion et écrasé, ou un outil qui n'est pas le bon, fait échouer le harnais (statut 4) au lieu de
   donner une image d'une autre scène. Il a trouvé plus que prévu : le **changement d'outil** vers le groupe des outils de repères
   (`setCurrentTool(Together)`) appelle `onDeactivate` du premier, qui oublie sélection et survol, si bien que `markers` (eMF et ZK) n'a
   **jamais** eu de point d'apparition sélectionné ni survolé (le panneau disait « Selected: none »), et que `spots` (ZK) n'avait ni spot de
   métal sélectionné ni survolé ; le déplacement du pointeur effaçait en plus le survol. L'état est posé après le changement d'outil, le survol
   après le déplacement. Les images changées sont **`height_brush`, `height_ramp`, `markers`** (et **`spots`** dans ZK) ; les autres, à 0 px.
   Pixels de chaque élément, comptés en retirant le dessin (`src/main` modifié à la main, jamais commis) et en comparant à l'image
   nouvelle (même compte dans eMF et ZK) :

   | Élément | Pixels |
   |---|---|
   | cylindre de la plage du pinceau (1 à 8) | 24 929 |
   | **les deux disques** du pinceau (`:803`, `:810`) | **0** |
   | étiquette de pente de la rampe (fond et texte) | 1 904 |
   | anneau de sélection du point d'apparition | 375 |
   | anneau de survol du point d'apparition | 69 |
   | ZK : anneau de survol / de sélection d'un spot de métal | 313 / 538 |

   **Les disques ne se voient pas, même à 8 / 1.** L'écart d'altitude (disque bas à -10, sous le terrain) n'était pas la seule cause : les deux
   disques appellent `drawCylinder(largeur, 0,2, 16, 1, …)`, et le quatrième argument est le nombre de segments (`ResourceColored3DObject:
   drawCylinder`, boucle sur `longs`, `lats` n'est pas lu) : un segment, un triangle sans aire. Les arguments sont permutés (`16, 1` au lieu
   de `1, 16`). Rien n'est dessiné, ni avant ni après ; je n'ai pas corrigé (le code de rendu doit rester celui d'avant) : un `[FIX]` à
   part, ou R4.6d (qui change alors l'image du pinceau de la forme de deux disques, pixels à montrer, Q-R4-19). La plage 1 à 8 est gardée :
   le cylindre est entier dans la vue. L'étiquette est **hors de la colline** (rampe de (26, 30) à (42, 38)) et visible ; son texte est en
   **miroir** dans l'image (« 3.7° » se lit à l'envers) : constat, non corrigé, à regarder en R4.6d. Les points d'apparition sont posés sur
   des crêtes de l'ondulation, loin des collines (avant : derrière la colline, des fragments de l'anneau). Le soleil : `ApplScene.
   applySunLightConfig` (`:232`) **lit l'horloge à chaque appel**, seuls les corps animés s'en servent ; le harnais pose
   `setAnimated(false)` sur chacun et le vérifie. La formule « l'horloge n'est jamais lue » de `CLAUDE.md` et du script est corrigée
   (§7, « R4.6a », dit de même « n'atteint aucune image » : exact, pas « jamais lue »). **Code mort** : §1.2 corrigé (`drawGroundLine:1274`
   n'est pas un site vif ; `ToolContext:95`, `BrushOverlayRenderer:48`, `ToolMapHeight:1508` notés).
4. **Le mélange du damier, mal expliqué** (deux fois ; la forme finale est celle de « R4.6b : corrections » plus bas). Les couleurs du damier
   ont l'alpha 1 (`ToolMapHeight:1443-1444`), mais **le mélange a un effet de pixels** : les deux shaders de couleur (gale `simple3D.vert`, ege
   `shapeNative.vert`) écrivent `io_color = vec4(in_colors.xyz, 0.3)`, si bien qu'un dessin opaque de la façade qui hérite du mélange allumé
   est dessiné à **30 %** (0,3 × couleur + 0,7 × ce qu'il y avait). Le damier est le **premier dessin de la façade de la frame** : il hérite
   l'état de `FacadeHandOff.give` (ewol `widget/FacadeHandOff.java:62-64` : `enable(flag_blend)`, `blendFuncAuto()`, test de profondeur
   éteint) ; `ResourceColored3DObject` n'allume le mélange que sous l'alpha 1 et l'éteint ensuite : après un dessin translucide, il est
   éteint, et les dessins opaques suivants le sont vraiment. L'image de référence `height_ramp.png` d'eMF montre les pixels du damier à 0,3 ×
   couleur + 0,7 × terrain. C'est la classe **état hérité** du §3.4 **et elle change les pixels** ; `blendFuncAuto` de `:1489` fixe la
   fonction de ce mélange hérité et ne doit pas être supprimé en croyant le mélange éteint. La règle de portage (R4.6d, R4.6e) est au §4.
5. **Harnais.** Le harnais a son statut : **4** (une scène non dessinée, dont les deux dessins diffèrent, ou dont l'état n'est pas tenu), distinct
   du **1** d'une image qui diffère (et du 2 d'un mauvais emploi ou d'un build périmé) ; 4 l'emporte. Pas de crochet de test dans
   `src/main` : une dizaine de champs privés dans huit classes, que R4.6d et R4.6e réécrivent ; la réflexion avec lecture vérifiée
   (`verify`, nom du champ dans le message) échoue aussi fort, sans toucher le code de rendu. Les champs lus : `scene`, `tools`,
   `currentToolIndex`, `pendingStartupDialog`, `brushMode`, `maxBrush`, `minBrush`, `rampWidth`, `rampState`, `selected`, `hovered`,
   `selectedSpot`, `hoveredSpot`, `selectedLayerIndex`, `selectedZoneIndex`, `selectedEntity`, `hoveredEntity`, `polygonPoints`,
   `pathPoints`, `pathState`, `positionRay`. **R4.6d doit garder `MapToolInterface.onDraw(Map)` et atteindre `ViewShapes` par la portée
   (§2.1)**, sinon mettre à jour dans le même commit la classe `Together` d'`EditorReferenceScenes` (eMF `:866`, ZK `:952`), qui appelle
   `tool.onDraw(map)` de trois outils pour tout dessiner dans une image : elle échoue à la compilation, pas en silence.
6. **Le quatrième compteur** valait 0 pour toujours et ne voyait pas les 41 / 56 dessins de `ResourceColored3DObject`. Il les compte
   maintenant (un appel `draw`, `drawLine`, `drawCone`, … sur un nom que le fichier déclare de ce type) : plafonds **41** (eMF) et **56**
   (ZK), exacts, morts compris (§1.2) ; les quatre compteurs sont **2 / 0 / 25 / 41** et **2 / 0 / 35 / 56** (§3.2 et §7 « R4.6a »
   disaient 0 pour le dernier). Un test sur un échantillon (huit tests par éditeur, un de plus).
7. **Preuve.** `compare` à **0 px** (vue et interface) : eMF 12 / 12, ZK 14 / 14, chacun **deux fois**, depuis deux chemins de dépôt
   différents ; `record` : quatre dessins égaux pour chaque scène réenregistrée. Les autres filets, sur les clones de scratch : ewol
   `ui-reference.sh compare` **24 / 24** à 0 px ; ege `scene-check.sh compare` **6 / 6** à 0 px (et le contrôle « widgetoff contre widget »
   137 px pour 150, inchangé) ; dementia `reference-images.sh compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, **9 / 9** à 0 px. Suites : eMF **52
   tests**, ZK **43** (les 51 et 42 de R4.6a, plus le test du quatrième compteur), 0 échec ; les cliquets verts.

### R4.6b : corrections (2026-12-08)

Corrections du relecteur de R4.6b, sur ege `develop` : `09669b4` (`DepthGap`), `e80f14d` (le harnais et trois cas), `f16abd3` (l'avertissement),
`9c98a55` (la documentation d'ege) ; `src/main` d'ege ne change que par `f16abd3` (une ligne, l'avertissement) et des commentaires. Sur les
clones de scratch de gale `develop`, etk, ewol, eMapRender, eFlora, eMapFactory et un dépôt Maven privé ; rien n'est commis dans les éditeurs.

1. **Le mélange hérité change les pixels du damier.** §7 « R4.6a : corrections », point 4, le disait sans effet « parce que l'alpha vaut 1 » : faux.
   Les shaders de couleur écrivent l'alpha 0,3 ; le damier de `ToolMapHeight.drawCheckerMesh` est le premier dessin de la façade de sa frame,
   il hérite du mélange que `FacadeHandOff.give` laisse allumé (ewol `FacadeHandOff.java:62-64`) et il est à **30 %** (0,3 × couleur + 0,7 ×
   terrain : `height_ramp.png` d'eMF). Corrigés : ce point 4, §2.4, §1.2, §3.3, §3.4, la table de §2.1, la javadoc de `ViewShapes` et `CLAUDE.md`
   d'ege. La règle de portage de R4.6d et R4.6e est au §4 (« Règle de l'état hérité ») : les couleurs du damier reçoivent un alpha sous 1
   (le shader force 0,3 : mêmes pixels) et la sonde rapporte chaque dessin d'alpha 1 qui précède le premier dessin translucide de la frame.
2. **Le contrôle ne voyait pas l'état hérité.** Il commençait la façade mélange éteint. Il donne maintenant à la façade, avant ses dessins, l'état
   que laisse `FacadeHandOff.give` (`enable(flag_blend)`, `blendFuncAuto()`, test de profondeur éteint). Un triangle translucide sans aire
   précède chaque cas sauf les `inherit_` (la façade éteint le mélange après tout dessin translucide : on compare la forme, non l'état) ; les
   24 cas d'avant gardent leurs comptes **à l'identique** (mêmes pixels de *full*, *nodepth* à 0). **27 cas** : 24 + 3 `inherit_` :

   | Cas | full | nodepth | Lecture |
   |---|---|---|---|
   | `inherit_opaque_first` (le damier opaque, premier dessin) | **11 620 px** (126 niveaux) | 11 620 | 30 % contre 100 %, le même compte sans test de profondeur : le mélange seul |
   | `inherit_alpha_first` (le même damier, alpha 0,99) | **0 px** | 0 | l'alpha sous 1 : ViewShapes mélange à 0,3 comme la façade |
   | `inherit_order` (opaque, translucide, opaque) | 4 324 px | 4 667 | seul le premier dessin diffère : après un dessin translucide, la façade est opaque |

   Sous GL : 14 cas à 0 px, 10 cas *contact* aux comptes de R4.6b (2, 9, 21 606, 4, 6, 497, 1, 6, 195, 7), 3 `inherit_` ; sous Vulkan (lavapipe,
   `-Dgale.debug=true`, synchronisation comprise) : **27 cas dessinés, 0 message de validation**. Le script exige les comptes exacts des
   `inherit_` (`INHERIT_EXPECT`).
3. **`DepthGap` était trop permissif.** Il prenait l'écart le plus petit entre deux surfaces voisines **quelconques** : une égalité derrière la
   surface visible passait (la bande doublée de la sphère a un écart de 0 partout). Il ne compte plus que les paires que le test de profondeur
   décide : la **surface la plus proche qui écrit la profondeur** contre chaque autre, et **une forme contre le terrain**. `DepthGapTest` (6
   tests, dont « une égalité derrière la surface de devant ne passe pas » et « deux formes derrière celle de devant »). Rejoué : les 10 cas
   *contact* sont expliqués, aucun pixel inexpliqué (`alone=0`), écart décisif au plus 20,5 niveaux (cube en lignes) :
   7 cas entièrement décidés par une paire (`lines_on_ground` 1,3, `cube_line` 20,5, `water_flat` 4,6, `draw_written` 0,9, `disc_coplanar` 0,
   `square` 0,4, `triangles_coplanar` 0) ; **trois cas ne le sont qu'en partie**, avec la règle stricte seule ils échouaient
   (`sphere_buried`, `capsule`, `session` : 5 817, 3 597 et 1 891 niveaux) : leurs **7 pixels** (5, 1, 1) sont l'égalité d'une forme avec
   elle-même (la bande doublée, point 6), qui se voit **derrière** la surface qui gagne parce que l'ordre de dessin la fait passer le test avant
   elle. Ils sont comptés à part (`self`) et à deux conditions : le pixel **diffère aussi sans terrain** (variante *only*) et deux formes y sont à
   32 niveaux au plus. Les autres pixels de ces trois cas (1, 0 et 6) sont décidés par une paire ordinaire (0,7 ; 0 ; 2,6 niveaux).
4. **Volume de sommets par frame, mesuré** (§5). Les appels des éditeurs rejoués dans `RingAllocator` de gale (le calcul de l'anneau de GL, par
   dessin : 12 octets par sommet, alignement 16, plus le bloc de 256 octets de chaque dessin), sur la plus grande carte (**1 024 × 1 024
   cellules**, `NewMapDialog` : de 16 à 1 024), normales affichées (`ApplScene.drawNormals` : un `drawLine` par tronçon de 64 × 64 cellules,
   deux sommets par face, deux faces par cellule : 4,19 millions de sommets, **48,1 Mio**), plus la rampe de la hauteur au plus large (150 000
   cellules du damier : 0,9 million de sommets, 10,3 Mio), plus le plan d'eau (1 536 sommets) : **58,4 Mio par frame** ; la région grossit 4 →
   8 → 16 → 32 → **64 Mio** (4 agrandissements dans les premières frames, puis aucun), l'anneau de 2 frames en vol tient **128 Mio** et ne
   rétrécit pas. Le plafond est de 256 Mio la région : **23 %**. Les normales seules : 48 Mio, région de 64. Carte de 512 : 12 Mio, région de
   16. Le pire absurde (le damier sur toute la carte de 1 024, 120 Mio) tient aussi (région de 128 Mio, anneau de 256 Mio). **Rien à
   corriger** ; à noter : l'anneau de 128 Mio reste en mémoire après que les normales sont éteintes, et un `RenderException` n'arrive qu'au-delà
   de 256 Mio de sommets par frame, soit 22 millions de sommets (un damier de plus de 3 millions de cellules, que la carte ne contient pas).
   (La mesure est un calcul sur les sites d'appel, non un temps de frame : le temps de frame est celui de R4.6d.)
5. **L'avertissement hors portée** est donné **une fois par processus** (`ViewShapes.open` ne le remet plus à zéro) : un dessin hors portée ne
   loguait pas une fois par frame. `ViewShapesTest` : un avertissement pour trois dessins, puis aucun de plus après une portée.
6. **La première bande doublée de la sphère et de la capsule de gale est GARDÉE**, par décision de la session principale (Q-R4-23, un portage
   fidèle) : `ShapeGeometry` la reproduit, elle n'est visible que sur les sphères et les capsules translucides, et les éditeurs ne l'ont pas
   corrigée. C'est elle qui rend `sphere_buried`, `capsule` et `session` différents sans terrain (variante *only*, 12 + 1 + 1 px).

**Preuve.** ege `develop` `9c98a55` : `view-shapes-check.sh` sous GL (27 cas : 14 à 0, 10 *contact* aux mêmes comptes, 3 `inherit_`, `alone=0`)
et sous Vulkan (lavapipe, 0 message) ; `scene-check.sh compare` **6 / 6 à 0 px** (et « widgetoff contre widget » 137 px pour 150, inchangé) ;
suite d'ege **363 tests, 0 échec** (357 + `DepthGapTest` 6), `lourd`, une fois ; ege installé dans le dépôt Maven privé par `clean install
-DskipTests` depuis l'arbre égal à `origin/develop`.

### R4.6c : l'eau et le terrain texturé de ZK sur l'API (2026-12-08)

Sur `develop` (gale `226355c`, etk `44ba6d9`, ewol `4031ba0`, ege `2e7f1d7`, loader3d `b1ee10d`, eFlora `81aa534`, eMapRender `89fa552` avant le lot,
dementia `e5819954`, eMapFactory `0441ee8`, eMapFactoryZeroK `c8165e7`), clones de scratch et dépôt Maven privé.

**Commits.**

| Dépôt | Commits |
|---|---|
| eMapRender | `ad8dcd7` `[FEAT] Draw the water plane through the render API with the view shapes` (`rendering/WaterPlane.java:21,53`, plafond caché 24 → 22, notes) |
| eMapFactoryZeroK | `a1e6865` `[FEAT] Draw the textured terrain through the render API with the four-stage component` (`ApplScene.java:144-146`) ; `33de796` `[TEST] Record again the water line and the textured terrain…` (images `textured`, `water`) |
| eMapFactory | `c78def4` `[DOC]` (`CLAUDE.md`) ; `1a32bc9` `[TEST] Record again the water line…` (images `textured`, `water`) |
| gale | ce texte |

**Le code.** `WaterPlane` tient un `ViewShapes` (`ViewShapes.create()`) et appelle `draw(sommets, couleur, false, true)` : la portée de
`Ege3DSceneWidget.onDraw` (R4.6b) est celle d'`ApplScene.onDrawScene`, donc rien d'autre à changer dans les éditeurs. ZK construit ses
mailles texturées par `MapSceneBuilder.createTexturedChunkEntities` (comme eMF, qui fait la même chose depuis R4.4b) : le constructeur à
quatre `Uri` de `ComponentRenderMeshTextured`, programme natif `basicTexturedNative`, dessiné par `MeshDrawer`. Le constructeur à deux `Uri`
n'a plus d'appelant (sa note dit qu'il part avec les replis, R4.6g). Les cliquets : **eMapRender 3 / 0 / 22** (était 24, les deux mentions
de `ResourceColored3DObject` de `WaterPlane`) ; **eMF 2 / 0 / 25 / 41, ZK 2 / 0 / 35 / 56 inchangés** (`WaterPlane` est dans eMapRender et
le constructeur à deux `Uri` n'est dans aucun motif des éditeurs : le plan, §1.1, ne le comptait pas non plus) ; ege 32 / 1 / 72 inchangé.

**Les images qui bougent** (`compare` avant, à `develop` : eMF 12 / 12 et ZK 14 / 14 à 0 px, sur ege `2e7f1d7` avec `ViewShapes` ; les
`jars.txt` des deux lancements montrent que seul `emaprender` change) : seules **4 scènes sur 26** bougent, la vue 3D seule (l'interface reste à 0 px) ; les 22 autres restent à **0 px**.

| Scène | px de la vue | Classe | Preuve |
|---|---|---|---|
| eMF `textured` | 36 | contact | 36 / 36 à un écart de profondeur de 2,1 niveaux au plus |
| eMF `water` | 19 | contact | 19 / 19, 3,5 niveaux au plus |
| ZK `water` | 19 | contact | les mêmes 19 px qu'eMF, au pixel |
| ZK `textured` | 57 | contact (56) + **programme** (1) | 56 / 57 à 2,1 niveaux au plus ; le 57e, `(751, 757)`, est la classe *programme* |

*Contact, la preuve.* Une analyse de profondeur par pixel (scratch, non commise, un crochet de test dans l'application des images) : pour
chaque pixel qui diffère de la référence, la profondeur, en double précision, du plan d'eau et de la **surface la plus proche du terrain**
(les triangles des mailles envoyées, la caméra et la projection de la vue), et l'écart entre les deux en niveaux du tampon de 24 bits ; un
pixel est *contact* si cet écart est de 32 niveaux au plus (la borne de R4.6b). Elle ne regarde que l'eau contre la surface de tête (la
première version de `DepthGap`, trop permissive, prenait deux surfaces quelconques : celle-ci non). Résultat : **130 pixels de 130, écart
maximal 3,5 niveaux** (eMF 36 + 19, ZK 56 + 19 ; le plus grand canal change de 54 à 55 niveaux : un pixel qui prend l'autre côté). L'ablation
(le plan rapproché de la caméra de 0,2 %) ne donne pas 0 px, comme en R4.6b : la ligne où le plan coupe le relief reste une égalité, quel
que soit le relèvement ; l'analyse, pas l'ablation, est la preuve. Crops (référence | nouveau, ×10, autour de six pixels de chaque scène,
et les masques de différence) dans `~/.cache/claude-r46c-crops/`.

*Programme, la preuve* (nouvelle classe, un pixel, ZK seul). Le terrain texturé de ZK passe du programme hérité `basicTextured` (façade)
à son jumeau natif `basicTexturedNative` (API) ; un trait rouge d'un pixel de la texture du terrain, vers le coin bas droit de la vue, est
échantillonné par l'un et pas par l'autre. Preuves : (1) **eau coupée** (scratch, `textured` sans plan d'eau), l'ancien et le nouveau terrain de
ZK diffèrent d'**un pixel exactement**, `(751, 757)` : (48, 104, 78) devient (194, 30, 61) ; (2) la référence d'eMF, qui a le jumeau natif
depuis R4.4b, a ce pixel en (194, 30, 61), et la vue `textured` de ZK, après le lot, est égale à celle d'eMF **à 0 px** (avant, 33 px
d'écart : la façade contre l'API) ; (3) l'écart de profondeur de ce pixel avec l'eau est de 1 575 niveaux : ce n'est pas un contact. Le
même pixel changeait déjà seul en n'essayant que le terrain (eau de la façade) : 33 px, dont lui. Pas de correction : c'est le
comportement du jumeau natif, déjà livré dans eMF.

*Réenregistrement* : images `textured` et `water` des deux éditeurs seulement, dans des commits à part avec la classe et les comptes en
corps de message ; `record` : quatre dessins égaux chacune ; `compare` ensuite **eMF 12 / 12, ZK 14 / 14 à 0 px**.

**Hors des classes : l'état de mélange hérité, avec l'eau allumée (non réenregistré, signalé).** Les scènes des filets n'ont d'eau
que dans `textured` et `water` ; aucune ne dessine un damier ou un remplissage avec de l'eau. Mesure de scratch (l'eau allumée à 0,8 dans
**toutes** les scènes, avant et après) : `height_ramp` 28 516 px, `height_polygon` 182 262, `height_path` 48 273, `height_brush` 1 412,
`markers` 275, `welcome` 412 (un niveau), `guides` 11 (deux hors du plan d'eau), les autres scènes ne montrant que le contact. Cause : le plan
d'eau était le **premier dessin de la façade** de la frame et, translucide, il **éteignait le mélange en sortant** ; le damier, qui hérite
le mélange de `FacadeHandOff.give` (§7 « R4.6a : corrections », point 4) et dont les shaders écrivent un alpha de 0,3, était donc **opaque
quand la carte a de l'eau** et à **30 % quand elle n'en a pas** (les images commises). Le plan d'eau sur l'API ne touche plus l'état de la
façade : les cartes avec eau montrent maintenant le damier à 30 %, comme les cartes sans eau (même image que les références sans eau). Ce
n'est pas la classe *contact* : aucune image commise le montre, et rien n'est réenregistré. La règle de R4.6d (§4, « Règle de l'état hérité » :
les couleurs du damier reçoivent un alpha sous 1, mêmes pixels que les références sans eau) fixe le damier à 30 % **aussi** pour les cartes avec
eau : ce qui était, par accident, opaque avec de l'eau devient donc à 30 % pour de bon, sauf si R4.6d en décide autrement (le damier opaque
demanderait un alpha de 1 dans le shader, donc une autre image de référence). Entre R4.6c et R4.6d, les cartes avec eau montrent le damier et les
formes opaques dessinées en premier à 30 %. À faire en R4.6d : une scène `height_ramp` **avec eau** dans les filets.

**Vulkan.** Le plan d'eau : la classe réelle `WaterPlane` (chargée par réflexion, eMapRender sur le chemin de classes de scratch) est dessinée
par `tools/view-shapes-check.sh vulkan` (cas de scratch ajouté aux 24 : **25 cas**), lavapipe seule, sans X, couche de validation et sa
synchronisation : **0 message de validation** de l'instance à sa destruction. Le terrain texturé de ZK : **non vérifiable sans fenêtre** (le
harnais des éditeurs sous Vulkan est R4.6i ; `TerrainRenderApiTest` ne dessine que sur le périphérique nul) ; le programme est celui qu'eMF
dessine déjà par l'API.

**Autres filets, à 0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`) : ewol `ui-reference.sh compare` **24 / 24**, ege `scene-check.sh compare` **6 / 6** (et
le contrôle « widgetoff contre widget »), dementia `reference-images.sh compare` **9 / 9**.

**Suites** (une fois chacune, `lourd`, en arrière-plan) : eMapRender **93 tests**, eMF **52**, ZK **43**, ege **357**, 0 échec ; le
cliquet d'eMapRender, à 22, est vert.

**Sur ege `9c98a55`** (les corrections de R4.6b, arrivées pendant le lot ; `DepthGap` corrigé ne change aucune image des éditeurs) : ege
réinstallé (`clean install -DskipTests`), puis eMF `compare` **12 / 12**, ZK **14 / 14** (aux images réenregistrées ci-dessus, à 0 px) et ege
`scene-check.sh compare` **6 / 6** à 0 px, de nouveau.

**Écarts et limites.**
- La portée de `ViewShapes` n'existe que dans `Ege3DSceneWidget.onDraw` : un `WaterPlane.draw` hors d'une vue ne dessine rien (avertissement). Les
  deux éditeurs n'appellent `draw` que dans `onDrawScene`.
- Le crochet d'analyse (scratch) lit les triangles dans les champs privés de `ResourceVirtualArrayObject` (`positions`, `indices`) par
  réflexion ; non commis.
- Les deux défauts de R4.6a (disques du pinceau à segments permutés, étiquette de rampe en miroir) ne sont pas touchés : R4.6d.

### R4.6d : eMapFactory quitte la façade (2026-12-08)

Sur `develop` : gale `871ce76`, etk `44ba6d9`, ewol `4031ba0`, ege `9c98a55`, loader3d `b1ee10d`, eFlora `81aa534`, eMapRender `ad8dcd7`
(puis `8b54aae` : un commentaire), dementia `e5819954`, eMapFactory `1a32bc9` avant le lot, dans des clones de scratch et un dépôt Maven privé.
R4.6e (ZK) tourne en parallèle sur son dépôt ; **aucun changement dans ege, eMapRender (code) ni ewol** : rien à reporter à l'autre session.

**Commits.**

| Dépôt | Commits |
|---|---|
| eMapFactory | `25ce153` `[CLEAN]` le code mort (`drawGroundLine`, `drawQuadFilled` de `ToolMapHeight`, `ToolContext.drawBrushOverlay`, `BrushOverlayRenderer`) ; `82a731a` `[FEAT]` le portage ; `5409129` `[TEST]` les cinq images *contact* ; `1721bf3` `[TEST]` les scènes `height_ramp_water`, `normals`, `normals_water` ; `731317a` `[FIX]` les points d'apparition opaques ; `c6ddc68` `[TEST]` `markers` (état hérité) ; `da57700` `[FIX]` les disques du pinceau ; `7071ed1` `[FIX]` les étiquettes à l'endroit |
| eMapRender | `8b54aae` `[DOC]` le constructeur à deux `Uri` n'a plus d'utilisateur (relecture de R4.6c) |
| gale | ce texte (décisions, §3.4, correction de « 3,6 » en « 3,5 niveaux » dans R4.6c) |

**Le code.** Les 38 sites vifs de `ResourceColored3DObject` (après le code mort : 41 − 3) passent à `ViewShapes` : dix fichiers (`ApplScene`, `Ground`,
`ToolMapHeight`, `ToolSpawnPoint`, `ToolObstacle`, `ToolFog`, `ToolObjectPlacer`, `ToolTexturePaint`, `ToolWater`, `BillboardText3D`), un
changement de type et de création par fichier, **les appels inchangés** ; `MapToolInterface.onDraw(Map)` est gardée (`Together` d'`EditorReferenceScenes`
compile sans changement). `BillboardText3D` lit la caméra et la projection de la portée (`ViewShapes.view()`, aucun dessin hors portée) et appelle
`drawMatrix(projection, caméra, modèle, true)` ; son fond passe par `ViewShapes.draw(…, false, true)`. `ToolMapHeight.blendFuncAuto` est retiré. La
profondeur du texte (Q-R4-20) est en R4.6f : `ewol.text.depth` n'est pas touchée. Le cliquet d'eMF est à **0 / 0 / 0 / 0** (`FacadeRatchetTest` à jour, 8 tests
verts) ; le plan de §1.2 disait 41 / 38 : mortes exclues, 38.

**Le mélange hérité, ce qui a été fait** (règle de §4 et décisions du 2026-12-08 de §6). La sonde de R4.6a, étendue (état appliqué par dessin **et** classe
du dessin : alpha 1 avant le premier dessin translucide de la frame, alpha 1 après, translucide ; suite des dessins de la frame la plus chargée), sur le code
d'avant : sites d'alpha 1 hérités à 30 %, par scène : `height_brush` les cônes du pinceau (`Ground.drawDynamicElement`, 988 dessins sur les 43 frames) ;
`height_ramp` le damier, le contour de la rampe, les poignées ; `height_polygon` le damier, les arêtes épaisses ; `height_path` le damier, les segments
épais, la bordure ; `markers` le premier point d'apparition (3 dessins, avant l'anneau). Hors du premier translucide de leur frame, les mêmes sites sont
opaques (`drawHandleSphere` du polygone et du chemin, le segment vivant bleu, les points d'apparition suivants, tous les dessins de `ToolObstacle` et
`ToolFog`, qui commencent par un dessin translucide). Choix, avec `InheritedBlend` (classe des outils, alpha 0,99) : **30 % partout** pour les damiers
(rampe, polygone, chemin), les arêtes et bordures du polygone et du chemin, le contour de la rampe, les poignées de la rampe et les cônes du pinceau ;
**opaques partout** pour les points d'apparition (décision « marqueurs opaques ») ; les dessins qui suivent un dessin translucide restent à l'alpha 1. Les
poignées de la rampe, les cônes du pinceau et le contour de la rampe ne sont ni des remplissages ni des chemins ni des marqueurs au sens des décisions :
ils gardent leur apparence d'avant, dite explicitement (confirmés : ils sont à 30 %). **[Corrigé en « R4.6d/e, corrections » : les copies miroir sont à 30 % aussi.]** Les copies *miroir* (deuxième polygone, deuxième
rampe) suivent un dessin translucide : opaques, comme avant, sauf leurs damiers (30 %). **Les normales** (`ApplScene.drawNormals`, alpha 1) : **elles ne dessinaient
rien** (corrigé, voir « R4.6d/e, corrections ») (`buildNormalLines` du maillage des chunks ne rend aucune ligne : 0 dessin sur `guides`, `normals`, `normals_water` et la session) ; `normals`
et `normals_water` sont donc à 0 px avant et après et gardent le jour où elles dessineront, opaques. Défaut ancien, à signaler (hors classes, non touché).
**La sonde après le lot** : 0 dessin de la façade par frame dans les 16 parties jouées (les 15 scènes et la session de 47 frames), première frame comprise (avant : jusqu'à
32 dessins par frame, 1 162 sur la scène la plus chargée) ; restitutions 3 par frame (jusqu'à 6) ; replis d'ege 0 ; **entrées de la façade** : 26 par frame en régime établi, 190 à 297 à la première
(avant : 26 à 651 en régime établi), qui ne viennent plus d'eMF (cliquet à 0) : le bloc de la façade d'`Ege3DSceneWidget` et ewol, à R4.6f. Aucun dessin de l'éditeur
n'hérite plus d'un état : tout passe par `ViewShapes`, où l'alpha dit le mélange.

**Les images** (`compare` du code d'avant, à `develop` : 12 / 12 à 0 px, puis après le portage seulement la vue 3D bouge, l'interface reste à 0 px) :

| Scène | px de la vue | Classe | Preuve |
|---|---|---|---|
| `height_brush` | 2 | contact | 0,64 niveau au plus |
| `height_ramp` | 7 | contact | 1,53 |
| `height_polygon` | 29 | contact | 3,81 |
| `height_path` | 108 | contact | 2,47 |
| `markers` | 55 | contact | 3,90 |
| les sept autres (`flat`, `textured`, `water`, `paint`, `objects`, `guides`, `welcome`) | 0 | — | — |

*Contact, la preuve.* L'analyse de `DepthGap` d'ege (`09669b4`, la règle stricte : la surface de devant qui écrit la profondeur contre chacune, et une forme contre le
terrain), jouée sur **les surfaces de la frame** : les triangles des maillages des chunks (lus par réflexion dans `ResourceVirtualArrayObject`), les dessins de `ViewShapes`
(un crochet d'une copie de scratch de `ViewShapes.open`, `triangles` et `drawLine`, qui garde le sommet, la matrice et les drapeaux de chaque dessin) et la projection et la
caméra de la vue. **201 pixels sur 201 à un écart de 3,9 niveaux du tampon de 24 bits au plus, aucun sans paire** ; la borne est 32. `DepthGap` est celui d'ege, commis
et testé (`DepthGapTest`) ; **le crochet et l'application d'analyse ne sont pas commis** (ils touchent `ViewShapes` et lisent des champs privés), mais la preuve se rejoue :
leurs sources sont dans le scratch de la session. Crops (avant | après | différence, ×8) dans `~/.cache/claude-r46d-crops/contact_*.png`.
Réenregistrées dans `5409129`, quatre dessins égaux chacune.

*État hérité, `markers`* (décision « marqueurs opaques ») : le premier point d'apparition, vu à 30 % avant, est opaque : **223 px** de la vue, tous dans sa silhouette
(402,321 à 420,344). Code dans `731317a` (`[FIX]`), image dans `c6ddc68`, crop `markers_spawn_opaque.png`.

*Les deux défauts de R4.6a, chacun dans son `[FIX]`, avec son image.*
1. **Les disques du pinceau** (`da57700`) : `drawCylinder(largeur, 0,2, 16, 1, …)` : les arguments `lats` et `longs` permutés (le quatrième est le nombre de segments : un triangle
   sans aire). `(…, 1, 16, …)` : le disque rouge en haut et le bleu en bas de la plage du pinceau apparaissent. `height_brush` : **15 492 px** de la vue, tous dans l'emprise des
   disques (404,269 à 550,474). Crops `height_brush_discs_crop.png`, `height_brush_discs_full.png`.
2. **Les étiquettes de pente** (`7071ed1`) : le texte n'était pas en miroir mais **à l'envers** (tourné de 180° autour de l'axe de vue : « 3.7° » se lit « °L.Ɛ ») ; la cause :
   `BillboardText3D.invertCameraRotation` retournait X et Y (« empiriquement les deux retournements sont requis », un réglage de l'époque de la façade) ; deux retournements
   sont un demi-tour. Les glyphes de `CompositingText` ont +X à droite et +Y en haut comme la caméra : la rotation inverse seule est juste ; les retournements sont retirés.
   `height_ramp` 480 px, `height_ramp_water` 480, `height_path` 1 743, rien d'autre. Crops `label_upright_*.png`.

*L'eau.* `height_ramp_water` (`1721bf3`) : la rampe sur une carte à l'eau (plan à 0,8). **Il n'y a pas de « avant » fidèle** : le plan d'eau passe par l'API depuis R4.6c et n'éteint
plus le mélange ; l'image est enregistrée avec le comportement d'après le portage. Le code de R4.6c (eau déjà sur l'API) donne la même image à 7 px de contact (ceux de `height_ramp`),
ce qui confirme le « 30 % partout ». Les références des cartes sans eau n'ont pas bougé au-delà du contact.

**Autres filets** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, mêmes clones, libs d'avant R4.6d inchangées) : ewol `ui-reference.sh compare` **24 / 24**, ege `scene-check.sh compare` **6 / 6** (et
« widgetoff contre widget » 137 px pour 150) , dementia `reference-images.sh compare` **9 / 9**, à 0 px. ZK (`develop` `33de796`, état de R4.6c, inchangé par ce lot) : `compare` **14 / 14** à 0 px.
**Suite** : eMF **52 tests**, 0 échec (une fois, `lourd`, en arrière-plan) ; le cliquet à 0 est vert. `compare` final d'eMF : **15 / 15 à 0 px** (vue et interface).

**Écarts et limites.**
- Les décisions de transparence ont été prises pendant le lot : les points d'apparition passent d'un état de scène à un autre ; la ligne « 30 % partout » est tenue
  par `InheritedBlend`, pas par un test : un nouveau dessin d'alpha 1 est opaque.
- `ApplScene.drawNormals` ne dessine rien (voir ci-dessus) ; une refonte des outils (regrouper les dessins, retirer les lancers de rayon dupliqués) reste après R4 (Q-R4-23).
- Les poignées et cônes à 30 % : confirmés par l'utilisatrice le 2026-12-08 (la règle s'étend aux copies miroir, voir « R4.6d/e, corrections »).
- Les entrées de la façade restantes (26 par frame) sont celles d'ege et d'ewol, que R4.6f retire.

### R4.6e : eMapFactoryZeroK sur les formes de la vue (2026-12-08)

Sur `develop` (gale `871ce76`, etk `44ba6d9`, ewol `4031ba0`, ege `9c98a55`, loader3d `b1ee10d`, eFlora `81aa534`, eMapRender `ad8dcd7`, dementia
`e5819954`, eMapFactory `1a32bc9`, eMapFactoryZeroK `33de796` avant le lot), clones de scratch et dépôt Maven privé. Décisions de l'utilisatrice
appliquées (2026-12-08, notées dans le bloc des décisions par R4.6d) : la classe *contact* acceptée ; **le damier et les remplissages / chemins des
outils à 30 % sur toute carte, avec ou sans eau** (alpha sous 1 explicite) ; **les normales et les points d'apparition opaques sur toute carte** (alpha 1,
dessinés opaques ; les cônes du pinceau et les poignées de la rampe sont revenus à 30 % par la décision de la fin du lot, ci-dessous) ; la classe *programme* acceptée (le réenregistrement de `textured`, `33de796`, tient) ; Q-R4-23 : portage tel quel, seul le
code mort part ; Q-R4-20 : le texte des étiquettes reste à R4.6f (`ewol.text.depth` n'est pas touché).

**Commits (eMapFactoryZeroK, dans l'ordre).**

| Commit | Contenu |
|---|---|
| `765e369` `[CLEAN]` | code mort : `BrushOverlayRenderer`, `ToolContext.drawBrushOverlay`, la surcharge de `Ground.drawDynamicElement` sans couleur, `ToolMapHeight.drawGroundLine` et `drawQuadFilled` ; cliquet 2 / 0 / 35 / 56 → 2 / 0 / 32 / 53 |
| `5707e24` `[FEAT]` | les 53 dessins vifs passent à `ViewShapes` (14 fichiers : type et création, appels inchangés), `BillboardText3D` lit la portée (`ViewShapes.view()`, `drawMatrix(P, V, modèle, true)`), `blendFuncAuto` retiré, alphas du §4 ; cliquet **0 / 0 / 0 / 0** |
| `f877d4c` `[TEST]` | images de la classe *contact* : `height_polygon`, `height_path`, `spots`, `startbox` |
| `0de94cb` `[TEST]` | images de la classe *état hérité* : `height_brush`, `height_ramp`, `markers` |
| `e2f0685` `[TEST]` | nouvelle scène `height_ramp_water` (15 scènes) |
| `4861554` `[FIX]`, `eb7e7c4` `[TEST]` | les deux disques du pinceau (arguments de `drawCylinder` permutés) ; image `height_brush` |
| `5084999` `[FIX]`, `ebf1f21` `[TEST]` | les étiquettes 3D à l'endroit ; images `height_ramp`, `height_ramp_water`, `height_path` |
| `40bd0ff` `[FIX]`, `1272c11` `[TEST]` | les cônes du pinceau et les poignées de la rampe à 30 % (décision du 2026-12-08, alignement sur eMF) ; images `height_brush`, `height_ramp`, `height_ramp_water` |

**Les alphas du portage** (règle de l'état hérité du §4, avec la décision du 2026-12-08). La sonde (le correctif de scratch d'R4.6a, avec l'alpha de la
couleur lu à chaque dessin, et la suite des dessins de la frame 30) sur le code d'avant : les dessins d'alpha 1 qui précèdent le premier dessin translucide de la frame, par site, dans
les 14 scènes de ZK : les cônes du pinceau (`Ground.drawDynamicElement`, `height_brush`, 26 par frame), le damier (`drawCheckerMesh`, rampe, polygone,
chemin), les arêtes épaisses du polygone et du chemin (`drawThickSegment`, 16 et 4 par frame), le contour du chemin (`drawPathOuterBorder`), le contour de
la rampe (`drawRampOutline`), les deux sphères de poignée de la rampe (`drawHandleSphere`), le premier point d'apparition (`ToolSpawnPoint.drawSpawn`,
3 dessins, les suivants sont opaques : l'ordre en décidait). Aucun site propre à ZK (`spots`, `startbox`, `guides`) : ses dessins sont translucides ou
suivent un dessin translucide. Traitement : **alpha 0,99** (bleu : le shader force 0,3, mêmes pixels) pour les **remplissages et chemins** : le damier de
la rampe, du polygone et du chemin, les arêtes du polygone (`outlineColor`, `mirrorOutlineColor`) et du chemin (`edgeColor`), le contour du chemin
(`borderColor`) et celui de la rampe (`border`, `falloffBorder`), **les cônes du pinceau et les poignées de la rampe** (décision de la fin du lot, plus bas),
`ToolMapHeight.BLENDED_ALPHA` ; **alpha 1, opaque** pour les **points d'apparition** et les normales (couleur d'alpha 1 par défaut ; aucune scène des filets n'en dessine : la scène
`guides` n'a que ses deux traits de symétrie, la session de la sonde n'a pas de dessin de la façade, les normales ne sont donc pas vérifiées en pixels).

**Les images qui bougent** (`compare` sur ege `9c98a55`, ZK `33de796` avant le lot : 14 / 14 à 0 px ; après le portage : 7 scènes sur 14, la vue seule, l'interface
à 0 ; les 7 autres à **0 px**) :

| Scène | px de la vue | Classe | Preuve |
|---|---|---|---|
| `height_polygon` | 29 | contact | 29 / 29 à 3,81 niveaux au plus |
| `height_path` | 108 | contact | 108 / 108 à 2,47 |
| `spots` | 66 | contact | 66 / 66 à 2,52 |
| `startbox` | 23 | contact | 23 / 23 à 2,10 |
| `height_brush` | 1 400 (premier portage, cônes opaques) | état hérité (1 398) + contact (2) | ablation : les cônes à 0,99 (les pixels d'avant) : 2 px, à 0,64 niveau ; **les cônes sont revenus à 30 %** (plus bas) |
| `height_ramp` | 307 (premier portage, poignées opaques) | état hérité (300) + contact (7) | ablation : les poignées à 0,99 : 7 px, à 1,53 niveau ; **les poignées sont revenues à 30 %** (plus bas) |
| `markers` | 278 | état hérité (**223**, le premier point d'apparition, opaque) + contact (**55**) | ablation : le premier point d'apparition à 0,99, l'arbre de la flèche écrivant toujours la profondeur : 55 px. **[Corrigé en « R4.6d/e, corrections » : 214 + 64 était un artefact de l'ablation.]** |

*Contact, la preuve.* `DepthGap` d'ege (le commité, `09669b4`, règle stricte : la surface de devant qui écrit la profondeur contre chaque autre, une forme contre
le terrain), rejoué sur chaque pixel de la vue qui diffère de l'ancienne image, sur les formes de la frame (un crochet de scratch dans `ViewShapes` qui
garde les appels, et les triangles du terrain lus dans `ResourceVirtualArrayObject`, non commis) : aucun pixel sans deux surfaces à 32 niveaux au plus.
*État hérité, la preuve.* L'image d'avant montre la forme à 30 % (0,3 × couleur + 0,7 × fond), la nouvelle à 100 % (compte de l'ablation ci-dessus ; crops
avant, après, différence dans `~/.cache/claude-r46e-crops/`). Réenregistrées chacune dans des commits à part avec leurs comptes en corps de message.

**Écart avec eMF (R4.6d), tranché le 2026-12-08.** Les mêmes sites, deux traitements : eMF gardait les cônes du pinceau, les poignées de la rampe et le contour de la rampe
à 30 % et ne rendait opaques que les points d'apparition ; ZK avait suivi la lettre de la décision (« les marqueurs opaques ») et rendu opaques les cônes et les poignées
(`height_brush` 1 398 px, `height_ramp` 300 px de plus que le contact). **L'utilisatrice a tranché : contour, poignées de la rampe et cônes du pinceau à 30 %, comme avant** ;
seuls les points d'apparition, les marqueurs opaques et les normales sont opaques. ZK est aligné sur eMF (`40bd0ff`) : les cônes et les poignées reçoivent l'alpha 0,99, avec
la règle d'eMF pour les cônes d'un miroir en mode montée / descente (ils suivent le cylindre translucide de la position primaire : le mélange est éteint, ils restent opaques,
comme avant le portage). Mesuré contre les images **d'avant le portage** (`33de796`, `REF_DIR` sur ses images) : `height_brush` **15 492 px** (les deux disques, corrigés ;
rien d'autre : le contact, 2 px, y est compris) et `height_ramp` **487 px** (480 de l'étiquette, corrigée, + 7 de contact). Contre les images de ce lot avant l'alignement :
1 400 et 300 px, exactement les pixels de l'état hérité. `markers` ne bouge pas. Réenregistrées dans `1272c11` (`height_brush`, `height_ramp`, `height_ramp_water`).

**La scène `height_ramp_water`** (15 scènes) : la rampe de `height_ramp`, l'eau à 0,3, ni symétrie ni spot (`verify` le tient). Pas d'« avant » fidèle (le plan
d'eau de la façade éteignait le mélange : le damier y était opaque) : enregistrée avec le comportement nouveau, quatre dessins égaux ; son damier, son contour et ses poignées sont à 30 %
comme ceux de `height_ramp` (même teinte au pixel près hors de l'eau).

**Les deux défauts d'R4.6a, corrigés dans leur commit** (même correction que celle d'eMF, voir le fait d'R4.6d s'il l'a poussée) : (1) les disques du
pinceau : `drawCylinder(largeur, 0,2, 16, 1, …)` devient `(…, 1, 16, …)` : `height_brush` 15 492 px, les deux disques apparaissent (crops :
`~/.cache/claude-r46e-crops/fix-brush-discs/`) ; (2) l'étiquette de la rampe n'était **pas en miroir mais à l'envers** (tournée d'un demi-tour : « 3.7° » se lisait
« °L.E ») : `invertCameraRotation` retournait les axes X et Y ; sans retournement le texte est à l'endroit : `height_ramp` et `height_ramp_water` 480 px,
`height_path` 1 743 px (crops : `~/.cache/claude-r46e-crops/fix-label-upside-down/`).

**La sonde** (la même, jouée sur le code d'après, les 15 scènes et la session de 51 images) : **0 dessin par la façade** dans chaque scène (`draws=0`), 0 dessin de repli
(`fallback=0`, 704 images) ; les entrées de la façade qui restent (26 par image en régime établi, 246 à la première) ne viennent plus de ZK (cliquet à 0) : c'est ewol
et le bloc de la façade d'`Ege3DSceneWidget` (R4.6f), et 3 restitutions par image (R4.6h).

**Autres filets, à 0 px** : ewol `ui-reference.sh compare` **24 / 24**, ege `scene-check.sh compare` **6 / 6** (et le contrôle « widgetoff contre widget »), dementia
`reference-images.sh compare` avec `REF_FUZZ=0 REF_MAX_PIXELS=0` **9 / 9**, eMapFactory `editor-reference.sh compare` **12 / 12** (non touché). ZK : **15 / 15** à 0 px.

**Cliquet** de ZK : **0 / 0 / 0 / 0** (`FacadeRatchetTest`, 8 tests, plafonds à 0 : il compte tout retour de la façade). Aucun changement dans un module partagé (gale, ege, eMapRender, ewol).

### R4.6f : ewol sans la façade, le bloc d'ege parti (2026-12-08)

Sur `develop` : gale `b35eba0`, etk `44ba6d9`, ewol `4031ba0`, ege `9c98a55`, loader3d `b1ee10d`, eFlora `81aa534`, eMapRender `8b54aae`, dementia `e5819954`,
eMapFactory `7071ed1`, eMapFactoryZeroK `1272c11` avant le lot, dans des clones de scratch et un dépôt Maven privé. **La profondeur du texte (Q-R4-20) n'est pas dans ces
commits** : elle est sur une branche locale, montrée avant d'être enregistrée (voir la fin).

**Commits poussés.**

| Dépôt | Commits |
|---|---|
| ege | `ed880de` `[FEAT]` `Ege3DSceneWidget` ne touche plus la façade (ni `push`, `setMatrix`, `setViewPort`, test de profondeur, ni `DrawsThroughFacade`) et `pass.begin()` sous tous les backends ; cliquet 32 / 1 / 72 → **26 / 1 / 70** ; `f0a1b34` `[TEST]` `SceneCheckApplication` sans la façade (la passe efface elle-même, comme sous Vulkan) |
| ewol | `f3f86fa` `[CLEAN]` `FacadeHandOff`, `DrawsThroughFacade`, `FacadeHandOffTest`, `ForeignDrawWidget`, le paramètre `facade` de `Widget.drawInClip` et ses appels de `ScrollableWidget`, `CompositingText.drawMatrix(Matrix4f, boolean)` et son abstrait (et l'alias `TextBase.draw(Matrix4f, boolean)`) ; la scène `billboard_text` passe à `drawMatrix(P, V, modèle, profondeur)` ; cliquet 10 / 0 / 3 / 0 → **0 / 0 / 0 / 0** ; `f41dd02` `[TEST]` `ui-reference-vulkan.sh` joue aussi `billboard_text` |
| gale | ce texte |

**Pixels sous GL, tous à 0 px** (`compare`, `REF_FUZZ=0 REF_MAX_PIXELS=0`, libs d'ewol et d'ege de ce lot installées dans le dépôt privé) : ewol `ui-reference.sh` **24 / 24**, ege `scene-check.sh` **6 / 6** (`widget` et `widgetoff` compris ; « widgetoff contre widget » 137 px pour 150, comme avant), dementia `reference-images.sh` **9 / 9**, eMapFactory `editor-reference.sh` **15 / 15**, eMapFactoryZeroK **15 / 15** (vue et interface). Aucun écart hors de la classe *profondeur du texte*.

**La sonde** (celle de R4.6a, jouée sur le code d'après, toutes les scènes des deux éditeurs, 597 images chacun) : **0 dessin de la façade, 0 dessin de repli** ; **entrées de la façade par image : 12 en régime établi** (avant : 26 ; 14 de moins : le bloc du widget), première image **183 à 269** (eMF) et **204 à 304** (ZK), avant 190 à 297 ; restitutions 3 par image. Les 12 qui restent ne viennent ni d'ewol ni du widget : un site de la sonde (pile de l'appelant) les donne : `Environement.bridgeToFacade` (2 : `setMatrix`, `setCameraMatrix`, R4.6g), les restitutions de gale (`GaleContext.flushFacade`, `lock`, `resetFlagState`, `unLock`, `threadHasContext` : R4.6h), `ResourceTexture2.updateContext` et `ResourceVirtualArrayObject.sendTo` (R4.6h). Pas d'entrée d'ewol ni d'ege-widget.

**Vulkan sur lavapipe.** ewol `ui-reference-vulkan.sh` : **24 scènes**, 0 message de validation, alpha 255, dans leurs bornes ; **`billboard_text` est jouable** (le chemin de la façade qui la refusait a disparu) : **13 px, 1 niveau** contre OpenGL, 0 message (borne `REST_billboard_text="13 1"`, mesurée) ; ege `scene-check.sh compare --backend vulkan` : **36 PASS, 0 FAIL** (`widget` et `widgetoff` compris : `pass.begin()` sous Vulkan ne les change pas).

**Suites** (chacune une fois, `lourd`, en arrière-plan) : ewol **2 081 tests**, 0 échec, 1 ignoré (2 086 − les 5 de `FacadeHandOffTest`) ; ege **363**, 0 échec ; eMapFactory **52** ; eMapFactoryZeroK **43**.

**Installations** dans `~/.m2` (`clean install -DskipTests`, arbres égaux à `origin/develop`) : ewol, ege.

**Écarts et limites.** `SceneCheckApplication` n'avait plus besoin de la façade : ses six scènes restent à 0 px sans elle. `ViewPass.begin()` est inchangé (sa javadoc ne dit plus « façade »). Les replis d'ege et leur `FacadeDepth` restent à R4.6g.

**La profondeur du texte (Q-R4-20, montrée à l'utilisatrice, approuvée le 2026-12-08, puis poussée).** `ewol.text.depth` et
`ewol.textEffect.depth` passent de `LESS` avec écriture à `LEQUAL` sans écriture (`DepthState.LEQUAL_READ`). Commits (ewol) : `59c4117` `[FEAT]` le changement, son
`UiTextTest`, `PITFALLS.md`, et `ui-shapes-check.sh` refondé (la preuve « le test de profondeur agit sur l'étiquette » devient « il ne change rien à une étiquette que rien
ne cache » : 0 px avec et sans lui sous OpenGL ; les bornes Vulkan de l'étiquette : 269 px par 2 niveaux, 329 par 12 à 4 échantillons, au lieu de 68 et 55 niveaux ; pas d'occulteur
dans `UiShapesRun` : l'occultation par le relief n'a pas de preuve à elle dans ce contrôle) ; `ef7acc2` `[TEST]` `billboard_text` réenregistrée.
*Mesure* (les mêmes `compare` à 0 px que plus haut, sur les libs d'ewol de la branche, rejoués après la mise à jour des éditeurs : eMF 16 scènes, ZK 18, dont `mirrors`, `normals`, `normals_water`) : **une seule image bouge, `billboard_text` d'ewol, 150 px** (largest 91 niveaux), en
colonnes d'un pixel aux jointures de deux glyphes (107 px dans la première étiquette, 43 dans la seconde) : là où le second quadrilatère d'une jointure échouait au `LESS` écrit
par le premier, l'ancienne image avait une colonne claire ; la nouvelle a le trait continu. **Les étiquettes des éditeurs ne bougent pas** : `height_ramp`, `height_ramp_water`,
`height_path` d'eMF et de ZK, et tout le reste des 16 scènes d'eMF et des 18 de ZK, **0 px** (leurs glyphes ne se recouvrent pas à cette taille) ; ege `scene-check` 6 / 6 et dementia 9 / 9 à 0 px.
Vulkan : `billboard_text` reste à 13 px, 1 niveau (bornes inchangées). Crops (avant | après | différence, ×8) dans `~/.cache/claude-r46f-crops/billboard_text-c0.png`, `-c1.png`
et `-overview.png`.

### R4.6d/e : corrections (2026-12-08)

Relecture de R4.6d et R4.6e. Clones de scratch de `origin/develop` (gale `b35eba0` au départ, loader3d `b1ee10d`, eMapFactory `7071ed1`, eMapFactoryZeroK `1272c11`), dépôt Maven privé.
Les mesures sont faites avant les commits ; les images sont comptées exactement (`REF_FUZZ=0 REF_MAX_PIXELS=0`).

**Commits.**

| Dépôt | Commits |
|---|---|
| eMapFactory | `e70ee35` `[FIX]` toutes les aides à 30 % ; `9ff4be2` `[TEST]` la scène `mirrors` ; `09ca743` `[TEST]` `guides`, `normals`, `normals_water` réenregistrées ; `461bf7b` `[DOC]` les commentaires de `BillboardText3D` |
| eMapFactoryZeroK | `e971e9e` `[FIX]` (même changement) ; `470191e` `[TEST]` `mirrors` ; `6b84e1d` `[TEST]` les scènes `normals` et `normals_water` (ZK n'en avait pas) ; `25b95c3` `[TEST]` `guides` réenregistrée ; `d660217` `[DOC]` `BillboardText3D` |
| loader3d | `3aff604` `[FIX]` `buildNormalLines` lit aussi `listFaces` |
| gale | ce texte |

**1. Les aides d'outil à 30 %, copies miroir et marqueur de rampe au repos** (décision du 2026-12-08, bloc des décisions de §6). Sites, identiques dans eMF et ZK (même classe
`InheritedBlend`, ZK n'a plus `BLENDED_ALPHA`) ; `ToolMapHeight.java` est le même fichier dans les deux éditeurs hors les noms de types, vérifié par `diff` :

| Site (eMF) | Avant | Après |
|---|---|---|
| marqueur vert de la rampe au repos, `drawRamp` (`:823`) | eMF 30 % ; **ZK opaque** | 30 % partout |
| arêtes de la copie miroir du polygone, `mirrorOutlineColor` (`:883`) | **eMF opaque** ; ZK 30 % | 30 % partout |
| contour et contour d'atténuation de la rampe, `drawRampOutline` (`:1286`, `:1301`) | **eMF : copie miroir opaque** (drapeau `first`) ; ZK 30 % | 30 % partout, le drapeau est retiré |
| poignées de la copie miroir de la rampe (`:862`, `:863`, cyan) | opaques dans les deux | 30 % |
| cônes de la copie miroir du pinceau, `drawBrush` (`:787`) | opaques en montée / descente dans les deux (règle de ZK `40bd0ff`, fondée sur une mauvaise raison : « ils suivent le cylindre translucide ») | 30 % : tous les cônes, primaires et miroirs, dans tous les modes |
| damiers, arêtes et contours primaires, poignées primaires, cônes primaires, damiers miroirs | 30 % | inchangés |

Restent opaques, comme décidé : points d'apparition, marqueurs opaques, normales ; et ce que la règle ne nomme pas (sphères et cônes verticaux des sommets du polygone et du chemin, segment vivant, lignes de chute).
Mesure sur les scènes existantes : **aucune ne bouge** (eMF 15 scènes, ZK 15 scènes, 0 px dans la vue et l'interface après le changement de code) : aucune ne montre une copie miroir ni le marqueur au repos, et leurs aides primaires étaient déjà à 30 %. Rien à réenregistrer pour ce point, en particulier ni `height_ramp`, `height_ramp_water`, `height_path` : **les scènes d'étiquettes ne bougent pas**.

**2. La scène `mirrors`** (16 scènes d'eMF, 18 de ZK avec les deux `normals`). Une carte symétrique sur les deux axes (guides de symétrie dessinés les premiers, comme sur toute carte symétrique), le pinceau
(montée / descente : cônes, cylindre, disques), la rampe qui s'ajuste (damier, contour, poignées, étiquette) et la rampe au repos (son marqueur), le polygone fermé (damier, arêtes épaisses), chacun
avec ses copies miroir. L'outil de l'éditeur prend la rampe (deux clics) ; trois autres instances de `ToolMapHeight`, mises en état par leurs champs, sont dessinées avec lui (`Together`). **Il n'y a pas d'« avant » fidèle** :
la façade dessinait ces formes opaques après les guides ; l'image est enregistrée avec la règle, et garde chaque aide miroir. Les deux éditeurs dessinent **la même vue 3D à 0 px**. Pour mémoire, ce que l'alignement change dans cette scène (la scène contre le code d'avant l'alignement) :
eMF **4 537 px**, ZK **925 px** de la vue (crops avant | après | différence dans `~/.cache/claude-r46de-fix-crops/mirrors_before_after_diff_*.png`). **L'étiquette de pente de la rampe est dans l'image** : le changement de profondeur du texte (R4.6f, Q-R4-20) devait la déplacer, `mirrors` à réenregistrer avec `height_ramp`, `height_ramp_water` et `height_path` : **mesuré en R4.6f, 0 px**, rien n'est à réenregistrer (leurs glyphes ne se recouvrent pas à cette taille ; voir « R4.6f : corrections »).

**3. Les marqueurs de ZK : la coupure est 223 + 55, non 214 + 64.** Le code de `ToolSpawnPoint` est **le même** dans eMF et ZK (`arrowColor.a() >= 1.0f`, l'arbre de la flèche n'écrit la profondeur que s'il est opaque) : rien à aligner. Le « 214 + 64 » de ZK
venait d'une ablation qui mettait la couleur du premier point à 0,99, ce qui retirait aussi l'écriture de profondeur de l'arbre (8 px sans paire dans `DepthGap`, des artefacts de l'ablation) ; eMF avait gardé l'écriture (`>= 0,99`). Refaite à l'identique d'eMF (premier point à 0,99, l'arbre écrit la profondeur) :
ablation contre les images d'avant le portage (`33de796`) **55 px** (contact), contre les images de ce lot **223 px** (état hérité) ; total 278. C'est la coupure d'eMF (223 + 55) : les vues 3D de `markers` d'avant sont égales à 0 px dans les deux éditeurs, les 55 px sont les mêmes que ceux dont `DepthGap` a prouvé 3,90 niveaux au plus
en R4.6d. (L'attente « 222 + 56 » était approchée : la mesure donne 223 + 55.) Rien n'est réenregistré : la scène `markers` ne change pas.

**4. Les normales dessinent** (défaut ancien, hors classes). `buildNormalLines` ne lisait que `listPaletteFaces` ; les chunks du terrain sont construits avec des UV, leurs faces vont dans `listFaces`
(`ResourceMeshHeightMap.java:177` et `:235`) : plus aucune ligne depuis loader3d `6e80205` (2026-04-11). Correction dans loader3d (`[FIX]`) : les deux listes sont lues (le calque virtuel `"palette"` que `generateVBO()` ajoute à `listFaces` ne contient que des indices : aucune face comptée deux fois) ; test ajouté (chemin palette et chemin texturé, modes face et sommet), qui échoue sans la correction (48 lignes attendues, 0 obtenues).
Seuls utilisateurs : `ApplScene.drawNormals` d'eMF et de ZK. Les normales sont des lignes fines **opaques** (décision). Images de la vue qui changent, interface à 0 : **`normals` 20 346 px, `normals_water` 20 346 px, `guides` 10 707 px**, les mêmes comptes dans les deux éditeurs (ZK n'avait pas de scène `normals` : ajoutée, avec `normals_water`, 18 scènes) ;
réenregistrées dans des commits à part. Crops (avant | après | différence) dans `~/.cache/claude-r46de-fix-crops/normals_*.png`. Les autres scènes ne bougent pas.

**5. Commentaires** : la javadoc de `BillboardText3D` d'eMF ne doit pas accuser les matrices de l'API de rendu (elles sont celles de la façade : les deux retournements étaient un demi-tour depuis le début) ; celle de ZK disait « +Y vers le bas » (ewol est y-up) ; le commentaire « no depth-write » du texte était faux jusqu'à R4.6f (le texte 3D écrit la profondeur, `LESS`).

**Autres filets** (`REF_FUZZ=0 REF_MAX_PIXELS=0`) : eMF `compare` **16 / 16**, ZK **18 / 18**, ewol `ui-reference.sh compare` **24 / 24**, ege `scene-check.sh compare` **6 / 6**, dementia `reference-images.sh compare` **9 / 9**, tous à 0 px. Suites (une fois chacune, `lourd`, en arrière-plan) : eMF **52 tests**, ZK **43**, loader3d **52**, 0 échec. Les `compare` des éditeurs sont aussi à 16 / 16 et 18 / 18 sur ewol et ege à jour de R4.6f (`964b783`, `f0a1b34`).

### R4.6f : corrections (2026-12-08)

Relecture de R4.6f. Clones de scratch de `origin/develop` (gale `2eb3bdc`, ewol `ef7acc2`, ege `f0a1b34`, eMapFactory `461bf7b`, eMapFactoryZeroK `d660217`), dépôt Maven privé. Le texte 3D se dessine avec `DepthState.LEQUAL_READ` (test, pas d'écriture : Q-R4-20) ;
les aides d'outil sont à 30 % (`InheritedBlend`, alpha 0,99), les normales opaques.

**Commits.**

| Dépôt | Commits |
|---|---|
| eMapFactory | `[FIX]` les étiquettes de `ToolMapHeight` après toutes les formes de l'outil, les plus lointaines d'abord ; `[TEST]` `BillboardLabelsTest` ; `[FIX]` les lignes de normales d'un chunk gardées jusqu'à la réécriture de son maillage ; `[TEST]` `GroundNormalLinesTest` |
| eMapFactoryZeroK | les mêmes quatre, identiques |
| ewol | `[TEST]` la preuve d'occultation de l'étiquette (`-Dui.shapes.labelOccluder`, OpenGL et Vulkan) ; `[DOC]` « les étiquettes viennent en dernier » devient une règle des appelants |
| ege | `[DOC]` `FacadeHandOff` supprimé des commentaires, le coût d'une vue vide sous Vulkan |
| gale | ce texte |

**1. Les étiquettes en dernier.** Les étiquettes n'écrivant plus la profondeur, une forme dessinée après une étiquette passait par-dessus même derrière elle. `ToolMapHeight` (même fichier dans les deux éditeurs hors les noms de types) dessinait l'étiquette de pente
de la rampe dans la boucle des miroirs, à l'indice 0, avant le marqueur de survol, et celles du chemin une à une entre les formes. Une nouvelle classe `BillboardLabels` (`tools/`, identique dans eMF et ZK) garde les étiquettes de la frame (`add`) et les dessine
(`drawAll`) à la fin de `ToolMapHeight.onDraw`, **triées par profondeur de vue, les plus lointaines d'abord** (le Z de la position dans l'espace de la caméra). **Pixels : les 16 scènes d'eMF et les 18 de ZK restent à 0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`), `height_ramp`,
`height_ramp_water`, `height_path` et `mirrors` comprises : rien n'est gardé en local, rien à réenregistrer, pas de crops. (Aucune scène ne place une forme derrière une étiquette qui la recouvre : le correctif ne se voit pas dans les images, il est vu par `BillboardLabelsTest`, 4 tests sur l'ordre.)
`ewol/doc/PITFALLS.md` dit maintenant la règle que les appelants suivent : dessiner les étiquettes après toutes les formes de la vue, les plus lointaines d'abord (et la javadoc de `CompositingText.drawMatrix`).

**2. Une vraie preuve d'occultation.** `UiShapesRun` accepte `-Dui.shapes.labelOccluder=Z` : avant l'étiquette, une passe sur la fenêtre (`RenderPassDesc` avec `area` = la moitié gauche de `LABEL_BOX`, couleur `LOAD`, profondeur `CLEAR` à Z) ; la passe de la fenêtre d'ewol s'interrompt et se rouvre avec `LOAD`,
la profondeur conservée. L'API a une zone de passe : pas besoin d'un quadrilatère invisible. Z = 0,9 (l'étiquette est vers 0,967). `ui-shapes-check.sh` exige : moitié gauche, **839 px de différence** avec l'exécution sans occulteur (au moins 400 demandés) ; moitié droite et tout hors de la boîte, **0 px** ;
la même exécution sans test de profondeur (`labelDepth=false`) : **0 px** contre la référence sans profondeur. **OpenGL (llvmpipe) et Vulkan (lavapipe, 1 échantillon, couche de validation : 0 message avec l'occulteur) : 839 px, 0, 0, 0 dans les deux.** Les bornes de Vulkan contre OpenGL ne changent pas (269 px par 2 niveaux, 4 échantillons : 329 par 12).

**3. Le coût des normales.** `ApplScene.drawNormals` (eMF et ZK) reconstruisait et envoyait à chaque frame les lignes de tous les chunks (environ un million de sommets, 12,6 Mo, sur une carte de 512 × 512). `Ground` garde maintenant les lignes de chaque chunk (`ChunkNormalLines`, avec la longueur
pour laquelle elles ont été faites) et les invalide **là où le maillage d'un chunk est réécrit** : toutes les écritures du maillage de l'éditeur sont dans `Ground` (`updateMesh`, `updateMeshWithUV`, `updateMeshHeightsOnly`, `updateDirtyChunkHeights` (le chemin du pinceau, qui ne touche que les chunks sales), et la reconstruction en couleur par face) ; les lignes
repartent quand les normales sont masquées. `GroundNormalLinesTest` (7 tests dans chaque éditeur) : lignes construites une fois pour plusieurs frames ; autre longueur, autres lignes ; **une édition de hauteur invalide les chunks qu'elle change et seulement eux** (le test échoue quand on retire l'invalidation de `updateDirtyChunkHeights`, vérifié) ;
chaque reconstruction complète, celle en couleur par face et le dépôt des lignes invalident. **`normals`, `normals_water` et `guides` restent à 0 px** dans les deux éditeurs. *Limite* : le calcul est évité, l'envoi des sommets à l'API reste à chaque frame (`ShapeRenderer`, dans ege : R4.6g y travaille).

**4. Les détails.** Commentaires périmés de `BillboardText3D` (« LESS and writes it … until R4.6f ») dans eMF et ZK ; `ViewShapesCheckApplication` et `ege/CLAUDE.md` citaient `FacadeHandOff.java:62-64`, supprimé ; `ege/CLAUDE.md` se contredisait sur la passe de la vue (« commence au premier dessin » et « commence tout de suite ») : elle commence tout de suite, sous tous les backends, et sous Vulkan une vue qui ne dessine rien coûte une passe
et une interruption du segment d'ewol ; §7 R4.6d/e dit que `mirrors` est à 0 px (elle n'est plus à réenregistrer) et R4.6f dit 16 + 18 scènes ; `RENDER_R4_EWOL.md` §2.4 et §10 renvoient à Q-R4-20, appliquée.
**À suivre, pas maintenant** : déplacer `InheritedBlend` (l'alpha 0,99 des aides d'outil) dans `ViewShapes` d'ege ; un autre agent (R4.6g) change ege (replis, eMapRender, loader3d), le déplacement attend qu'il ait fini.

**Autres filets** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, tous à 0 px) : eMapFactory `editor-reference.sh compare` **16 / 16**, ZK **18 / 18** (vue et interface), ewol `ui-reference.sh compare` **24 / 24**, ege `scene-check.sh compare` **6 / 6** (et « widgetoff contre widget » 137 px pour 150, comme avant), dementia `reference-images.sh compare` **9 / 9**.
Suites (une fois chacune, `lourd`, en arrière-plan) : eMapFactory **63 tests** (52 + 11), eMapFactoryZeroK **54** (43 + 11), ewol **2 081 tests**, 1 ignoré ; 0 échec.

### R4.6g : les replis de la façade supprimés dans ege, eMapRender et loader3d (2026-12-08)

Sur `develop` avant le lot : gale `7aa22e2`, ege `8073a43`, eMapRender `8b54aae`, loader3d `3aff604`, dementia `e5819954`, manifeste `main`, dans des clones de scratch et un dépôt Maven
privé. Aucun repli n'avait d'appelant vivant (un composant, un ciel ou un projecteur d'ombre que l'API ne sait pas dessiner n'a plus de chemin de secours) : **tout est supprimé, rien n'est
porté**.

**Commits** (poussés dans cet ordre, après vérification).

| Dépôt | Commits |
|---|---|
| loader3d | `7fefac4` `[CLEAN]` les méthodes de dessin de la façade (`bind`, `render`, `unBind`) de `ResourceStaticMesh` et `ResourceMesh`, les créateurs, `setMode` et `getMode` qui prenaient un `OpenGL.RenderMode` ; cliquet 0 / 0 / 14 → **0 / 0 / 0** |
| ege | `5377c1e` `[CLEAN]` les replis des composants, du ciel et des ombres (voir ci-dessous) ; cliquet 26 / 1 / 70 → **0 / 0 / 0** |
| eMapRender | `c88f209` `[CLEAN]` les replis du terrain et des maillages texturés ; cliquet 3 / 0 / 22 → **0 / 0 / 0** |
| dementia | `d354940e` `[CLEAN]` suit ege : `CaptureRun`, `ObstacleShadowCaster`, `TreeShadowCaster`, `LampEntities` (constructeur à deux Uri) et leurs tests |
| manifeste | `4d35f64` `[DOC]` `CLAUDE.md` de la racine : ege exige `glslc` et `spirv-cross` quoi que dise `-Dexec.skip` (seul dementia peut les sauter) |
| gale | ce texte |

**ege.** Supprimés : `LightRender`, `ShadowRender`, `MaterialRender`, `MaterialsRender`, `MaterialRenderBase`, `PartRenderInterface`, `TransformRender`, `render/FacadeDepth` et ses tests, les
shaders hérités `skybox.*`, `shadow/depthPass.*`, `shadow/debugDepth.frag`, `simple3D.*` (les programmes natifs restent les seuls). Les composants n'ont plus qu'un constructeur de **deux Uri**
(les formes à quatre Uri disparaissent) ; sans l'API, un composant, un ciel ou un projecteur n'est pas dessiné (un avertissement, `ComponentRender.warnNotDrawn`), sauf les programmes de dialecte
hérité des éditeurs (`terrainFlat`, `basicPalette`, `wireColor`), dessinés par l'API sous GL (`LegacyReflection`). `ShadowCaster` est une interface fonctionnelle
`renderShadowDepth(ShadowDepthDraw)` ; les surcharges héritées de `Environement` et `SceneView.legacy` (ni projection ni rectangle) restent et ne dessinent rien qui demande une projection.
**Q-R4-25** : le `pom.xml` d'ege met `<skip>false</skip>` sur `shader-check`, `shader-build` et `shader-build-test` (`-Dexec.skip` est ignoré, comme pour ewol, Q-R4-18).
**eMapRender.** Le constructeur à deux Uri de `ComponentRenderMeshTextured` (faux-ami de la façade seule) et `basicTextured.vert/.frag` sont supprimés ; `ComponentRenderTerrain` prend
`(vertex, fragment, TerrainLights)` ; `TerrainLights` ne réclame plus la façade.

**Pixels, tous à 0 px sous GL** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, libs de ce lot dans le dépôt privé) : ewol `ui-reference.sh` **24 / 24** ; ege `scene-check.sh` **6 / 6** avec les shaders hérités
et avec les natifs, `widgetoff` compris (« widgetoff contre widget » 137 px pour 150, comme avant) ; dementia `reference-images.sh` **9 / 9** ; eMapFactory `editor-reference.sh` **16 / 16** ;
eMapFactoryZeroK **18 / 18**. Rien n'a bougé : aucun re-enregistrement.

**La sonde** (celle de R4.6a, variante de R4.6f, toutes les scènes des deux éditeurs) : **0 dessin de la façade, 0 dessin de repli** ; `bridgeToFacade` n'apparaît plus ; **entrées de la
façade par image : 10 en régime établi** (12 avant), première image 181 à 265 (eMF) et 202 à 300 (ZK) ; restitutions 3 à 6. Sites des entrées qui restent (sonde de pile, `welcome` et `flat` des
deux éditeurs), **tous dans gale** : `GaleContext.drawWithContext`, `operatingSystemDraw`, `flushFacade` (verrou, vidage et restitution du contexte), `ResourceTexture2.updateContext`,
`ResourceVirtualArrayObject.sendTo` avec `DeviceObjects` (`upload`, `glName`, `fitsInPlace`, `capacityFor`, `vertexArray`) et `GlFacadeDefaults.apply` à l'initialisation. Rien ne vient d'ege,
d'ewol, d'eMapRender, de loader3d ni des éditeurs : le reste est **R4.6h**.

**Vulkan sur lavapipe** : ege `scene-check.sh compare --backend vulkan` **36 PASS, 0 FAIL** ; dementia `compare --backend vulkan` **45 PASS, 0 FAIL**.

**Suites** (chacune une fois, `lourd`, en arrière-plan) : loader3d **51**, eMapRender **89**, ege **351** (363 avant : les tests des replis et de `FacadeDepth` partent ; `TestEnginePostProcessFrames`
dit maintenant qu'une vue héritée n'a ni projection ni rectangle et ne dessine aucun effet), dementia **3 539** ; 0 échec. `smoke.sh --lab` (dementia) et `eFlora/tools/lab-smoke.sh` : sortie 0, sans
erreur dans les journaux.

**Écarts et limites.** `ViewShapesCheckApplication` (outil de test d'ege) compare encore avec la façade par `FacadeMode.isUsable()` : il disparaît avec R4.6h. Le cliquet caché de dementia
(11 : `FrameCapture`, `ResourceVirtualArrayObject`) est inchangé, c'est R4.6h, comme `GaleContext` (verrou, vidage) et `ResourceTexture2.updateContext`.

### R4.6h : la façade OpenGL supprimée de gale (2026-12-08)

Sur `develop` avant le lot : gale `2b71c10`, ewol `ef7acc2`, ege `5377c1e`, loader3d `7fefac4`, eMapRender `c88f209`, eMapFactory `88b232d`, dementia `d354940e`, manifeste `4d35f64`, dans des clones de scratch et un dépôt Maven privé. Après R4.6g, plus aucun module n'appelait la façade : ce lot **la supprime dans gale** et fait de `org.lwjgl` une affaire du seul backend GL.

**Ce qui est supprimé** (gale, 114 fichiers, −13 126 / +1 246 lignes) : le paquet `backend3d` entier (`OpenGL`, `VertexArray`, `FacadeMode`, `PolygonMode`, `TextureFormat` de la façade, ...), `render.gl.GlInterop`, `GlFacadeVertexArray`, `GlFacadeDefaults`, `ForeignTargets`, `GlStateFlag`, la restitution de l'état à la façade (`handBack`, `restoreForFacade`, `isApiTouched`, l'instantané), `GaleContext.flushFacade` et le verrou de la façade, les ressources héritées (`ResourceProgram`, `ResourceShader`, `ResourceTexture`, `ResourceVirtualBufferObject`, `ResourceColored3DObject`, `backend3d.VertexArray`), leurs shaders (`simple3D.*`), leurs exemples et leurs tests, `FacadeModeGuard`, la moitié « façade » de `RenderApiCheck` (`FacadeGrid`, `FacadeProgram`, `FacadeInsideAPass`, la cellule 7).

**Ce qui passe dans le backend GL** (ou sur l'API).

| Ce qui vivait dans la façade | Où c'est maintenant |
|---|---|
| Envois immédiats de textures et de tableaux de sommets des ressources (`GlInterop.uploadForFacade`, `uploadBufferForFacade`) | `render.gl.GlUploads` (sans la règle d'un envoi par frame de l'API) ; `DeviceObjects` retombe sur `device.upload` sur un autre backend |
| Capture de la fenêtre (`backend3d.FrameCapture`, laissé en redirection par R4.6g) | `org.atriasoft.gale.render.FrameCapture` (la redirection est supprimée, les appelants ont déjà changé) |
| `OpenGL.hasContext()` (« suis-je sur le fil de rendu ? ») | `ResourceManager.enterRenderThread` / `leaveRenderThread` / `isOnRenderThread`, posés par `GaleContext` autour du dessin |
| `GlState` et ses énumérations (`Flag`, `BlendFactor`, `CompareFunc`, `PolygonMode` de la façade) | `render.gl.GlState`, `GlFlag`, `GlBlendFactor`, `GlCompareFunc`, `GlPolygonMode`, **privés au paquet** ; `GlStateCache` perd l'instantané et la restitution, et **chaque `GlDevice` a le sien** (plus de `SHARED`) |
| Valeurs par défaut de la façade (couleur d'effacement, mélange) | rien : une passe de l'API prend tout de son pipeline et de ses attachements ; une passe ne remet plus les framebuffers, le viewport ni le programme à sa fermeture (`foreignFramebuffer` ne sert plus qu'à la fenêtre) |

**`org.lwjgl` seulement dans `render.gl`** : `RenderApiLwjglRatchetTest` balaie maintenant **tout gale hors `render.gl`** (sources et classes compilées, plus seulement `render`, `window` et `context`). 19 fichiers de gale importent `org.lwjgl`, tous dans `render.gl`. Aucun autre module n'importe `org.lwjgl` (vérifié par le balayage de leur `LwjglImportRatchetTest` et par `grep` : il ne reste que des chaînes de test d'isolation audio de dementia et l'exclusion de `lwjgl-openal` de son `pom.xml`).

**Cliquets devenus bans.** Chaque `FacadeRatchetTest` (gale, ewol, ege et ses exemples, dementia, eMapRender, loader3d, eMapFactory, eMapFactoryZeroK) est remplacé par un `FacadeBanTest` (même gabarit, `MIN_FILES` par module) : il échoue si un nom de la façade revient dans `src/main` ou `src/test` (`org.atriasoft.gale.backend3d.` **n'importe où dans le code**, importé ou qualifié, `OpenGL.`, `OpenGL::`, `GlInterop`, `FacadeMode`, les ressources héritées et leurs méthodes de dessin), commentaires, chaînes et blocs de texte exceptés. Ce que l'ancien cliquet des exemples d'ege vérifiait en plus (`ResourceProgram.create`, shaders en `#version 450`) part avec les classes.

**Corrections d'R4.6g** (relecture sans bug ; chacune dans son commit).

| Constat | Commit |
|---|---|
| `ComponentRender.warnNotDrawn` : un avertissement par composant et par image | ege `d59449b` : une fois par classe, et rien tant que la vue ne peut pas être dessinée (`scene.canDraw()`), `ComponentRenderWarningTest` |
| Test perdu `aTextureComponentJoiningAComponentOfTheSceneIsAskedForAtOnce` | ege `416412e` : porté sur les constructeurs à deux Uri de `ComponentRenderApiTest` |
| Politique de construction des shaders : message de `ShaderTools`, `<skip>false</skip>` d'eMapRender, docs | gale `ecf82eb` (le message n'offre plus `-Dexec.skip` : ege, ewol et eMapRender l'ignorent) ; eMapRender `ad88393` (`<skip>false</skip>`) et `45c542a` ; manifeste `6f7399e` (seul dementia peut sauter les shaders) ; dementia `355fbad6` ; eFauna `7a2273c` |
| Références mortes et shaders orphelins | ege `c1fcd72` : `ShadowRender` (dans `EngineShadow`, `LabRendererShadowTest`), `simple3DNative.*` et sa mention de `CLAUDE.md` supprimés ; `wireColor.*` et `csm.glsl` gardés (la scène de contrôle les charge en dialecte hérité) |
| Surcharges héritées de `Environement` et `SceneView.legacy` | ege `afeffc8` : les surcharges à nom de caméra de `render`, `renderAhead`, `renderAfter`, `renderShadowMaps` et `SceneView.legacy` supprimées avec leurs tests (aucun appelant dans les clones) ; `Environement.viewOf` construit `new SceneView(name, camera, null, null)` |
| Les bans doivent trouver `backend3d.` partout | `FacadeBanTest` de chaque module (ci-dessus), commits `[TEST] Ban the names ...` : gale `2c111e9`, ewol `e32d13e`, ege `7516f45`, loader3d `0250834`, eMapRender `a1643c1`, eMapFactory `bec77e8`, eMapFactoryZeroK `29e217a`, dementia `d55143b2` |

**Commits.**

| Dépôt | Commits |
|---|---|
| gale | `ecf82eb` `[FIX]` message de `ShaderTools` ; `d1051b6` `[REFACTOR]` `GlUploads` ; `20c9ea5` `[CLEAN]` ressources héritées, exemples et tests ; `0d97118` `[REFACTOR]` les ressources sans moitié façade, le marqueur du fil de rendu ; `26a9a07` `[CLEAN]` la façade, son pont et la restitution (backend3d, `GlInterop`, `FacadeMode`, `GlState` déplacé, `RenderApiCheck` et `render-api-check.sh` sur l'API seule) ; `2c111e9` `[TEST]` ban et cliquet LWJGL ; `abadc4d` `[DOC]` ; `e5415fe` `[TEST]` shaders d'exemple des vérifications du périphérique |
| ewol | `711066f` `[TEST]` capture par `render.FrameCapture`, `e32d13e` `[TEST]` ban, `d216630` `[DOC]` |
| ege | `d59449b`, `416412e`, `c1fcd72`, `afeffc8`, `c7ccd39`, `12383af`, `80a47fa`, `e001ba6` (l'outil de contrôle des formes passe sur l'API seule : `ShapePort`, `DepthGap` et `Colored3DObjectCapture` supprimés), `7516f45`, `55d8d06` |
| dementia | `bca0d48a` capture, `459cf20e` plus de mode de la façade dans les tests, `d55143b2` ban, `355fbad6` `[DOC]` |
| eMapRender, loader3d, eMapFactory, eMapFactoryZeroK | un commit de ban et un de doc chacun (`a1643c1`/`45c542a`, `0250834`/`5471061`, `bec77e8`/`859038c`, `29e217a`/`272a1fe`), plus `ad88393` (eMapRender) et `88b232d` / `6239fda` (capture des éditeurs) |
| manifeste, eFauna | `6f7399e`, `7a2273c` `[DOC]` |

**Pixels, tous à 0 px sous GL** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, bibliothèques de ce lot dans le dépôt privé) : ewol `ui-reference.sh` **24 / 24** ; ege `scene-check.sh` **6 / 6** et `widgetoff` (la ligne « widgetoff contre widget » : 137 px pour 150, comme avant) ; dementia `reference-images.sh` **9 / 9** ; eMapFactory **16 / 16** ; eMapFactoryZeroK **18 / 18** ; dementia `scene-bench.sh compare` **5 / 5** (`village_day`, `night_fog`, `night_fog_msaa`, `range`, `range_impacts`). **Rien n'a bougé** : pas de recadrage, aucun re-enregistrement.

**Les autres filets.** Vulkan sur lavapipe : ewol `ui-reference-vulkan.sh` **24 / 24**, ege `scene-check.sh compare --backend vulkan` **36 PASS, 0 FAIL**, dementia `reference-images.sh compare --backend vulkan` **45 PASS, 0 FAIL**, `smoke-vulkan.sh` 360 images, 0 exception, 0 message de validation ; SDL : dementia `REF_WINDOW=sdl` **9 / 9** à 0 px ; gale `render-api-check.sh` (six images de l'API égales au pixel, deux fois ; l'anneau grandit à la cinquième ; le mode API égal à la grille ; sur Vulkan, 1 puis 4 échantillons, avec et sans débogage, 0 message de validation) et `--window sdl`, `gl-device-check.sh` (31 PASS, 0 FAIL). `smoke.sh --lab` de dementia et `eFlora/tools/lab-smoke.sh` : sortie 0, aucune exception. Le banc de dementia est un banc de pixels (pas de temps par image) : 0 px, rien à comparer en bruit.

**La sonde.** Il n'y a plus rien à sonder : `backend3d`, `GlInterop` et `FacadeMode` n'existent plus (le jar de gale n'en contient aucune classe, 0 entrée), et chaque module a un ban qui échoue au retour d'un nom. Les 10 entrées par image de R4.6g étaient toutes dans gale (`GaleContext`, `ResourceTexture2`, `ResourceVirtualArrayObject`, `DeviceObjects`, `GlFacadeDefaults.apply`) : ces sites sont supprimés ou passent par `GlUploads`.

**Suites** (chacune une fois, `lourd`, en arrière-plan) : gale **772** (4 ignorés), ewol **2 078** (1 ignoré), ege **349** (351 avant ; voir « R4.6h : corrections » : les tests des surcharges ne comptent pour rien dans l'écart), eMapRender **88**, loader3d **48** (51 avant ; voir « R4.6h : corrections » : le cliquet de la façade comptait 8 tests, le ban en a 5), eMapFactory **60**, eMapFactoryZeroK **51**, dementia **3 538** ; 0 échec.

**Écarts et limites.**
- Le cliquet caché de dementia (11 usages : `FrameCapture`, `ResourceVirtualArrayObject`) disparaît avec la façade.
- Un arbre de gale tout seul ne suffit plus à `gl-device-check.sh` : `simple3D.vert/.frag` (les programmes hérités qu'il charge) sont maintenant des ressources de test de gale.
- `ShapeGeometryTest` (ege) : une capsule à moins de 2 latitudes donne des sommets NaN (`evenLats` à 0), comportement de l'ancien objet, non documenté ; le contrôle des bornes l'écarte. **Corrigé en R4.6i** (ege `8ea73da`).
- **Pour R4.6i** : `ViewPass.suspend()` (ege) est encore `@Deprecated` « pour un dessinateur de la façade » (seul `ViewPassTest` l'appelle) ; `foreignFramebuffer` de `GlRenderPass` peut se simplifier (la fenêtre seule) ; `SHADER_LINT.md` cite `wireColor` d'ege (gardé) ; le réenregistrement des références n'a rien à faire ici.
  **Fait en R4.6i** (voir plus bas) : `ViewPass.suspend()` supprimé, `foreignFramebuffer` remplacé par `isWindow`, la capsule de moins de 2 latitudes refusée.

### R4.6h : corrections

Relecture de R4.6h : trois risques et des restes, chacun dans son commit. Les doubles de ce qui précède sont corrigés ici et à leur place.

| Constat | Correction |
|---|---|
| `CLAUDE.md` de gale disait encore que la façade `OpenGL` est dépréciée, muette sous `null` et qu'elle lève sous Vulkan (contredit la ligne 3 et `API.md`) | la proposition est supprimée |
| **Le ban de LWJGL ne voyait que `import org.lwjgl`.** `LwjglImportRatchetTest` (un par module) ne lisait que les lignes commençant par `import org.lwjgl`, dans `src/main` seulement : un `org.lwjgl.opengl.GL11.glEnable(...)` écrit en entier passait tous les tests et désynchronisait le `GlStateCache` du périphérique | le ban passe dans `FacadeBanTest` de chaque module (un seul test, le `code()` qui retire commentaires, chaînes et blocs de texte est déjà là) : `org\s*\.\s*lwjgl\w*(\s*\.\s*\w+)*` n'importe où dans le code de `src/main` et `src/test`, importé, importé en statique ou qualifié, sur plusieurs lignes ou avec des espaces (`org.lwjglx` aussi). `LwjglImportRatchetTest` est supprimé dans ewol, ege, dementia, eMapRender, loader3d, eMapFactory, eMapFactoryZeroK. Les chaînes d'`AudioIsolationTest` de dementia et `Widget.java:1140` d'ewol (`"org.lwjgl."`) sont des chaînes : elles ne comptent pas. Les labs d'eFlora, d'eArchi et d'eFauna reçoivent le même `FacadeBanTest` (ils ont un montage de tests) ; `ewolmaterialdesign` n'a ni test ni JUnit : rien à y ajouter, `grep` à 0. Gale garde `RenderApiLwjglRatchetTest`, plus strict (toute ligne, source et classes, hors `render.gl`). **Preuve** : un fichier de test inséré avec `org.lwjgl.opengl.GL11.glEnable(...)` et `org .\n lwjgl.opengl.GL11C.glGetError()` fait échouer `FacadeBanTest` dans ewol (`src/main`), dans les exemples d'ege (`samples/src/main`), dans dementia (`src/test`) et dans le lab d'eFlora, puis le fichier est retiré |
| **Portée de LWJGL dans le `pom.xml` de gale** (compile, donc transitive vers tous les modules) | **Non faisable proprement aujourd'hui.** Gale l'utilise à la compilation : Maven ne sait pas donner « compile à gale, runtime aux autres » ; seul `<optional>true</optional>` coupe la transitivité, et chaque module qui lance le backend GL (ewol, ege, loader3d, eMapRender, eMapFactory, eMapFactoryZeroK, dementia, les trois labs, les exemples d'ewol et d'ege : une douzaine de poms) devrait redéclarer les six artefacts LWJGL, leurs natifs (`lwjgl.natives` n'existe que dans le pom de gale) et `lwjgl3-awt`, sous peine d'un `NoClassDefFoundError` au premier `Gale.run` sur le chemin par défaut (AWT + OpenGL). L'API publique de gale ne montre aucun type LWJGL (`RenderApiLwjglRatchetTest` sur les classes compilées), mais le gain est celui du ban, désormais complet. Le découpage honnête est R5 (`gale-gl`, `gale-vk`, RENDER_VULKAN.md §1.7) : les applications dépendront de `gale-gl` à l'exécution. Rien ne change dans le pom |
| **Couverture perdue** : `backend3d/GlStateTest`, supprimé, testait aussi `render.gl.GlState`, toujours vivant | `render.gl.GlStateTest` : `startsInTheStateOfOpenGL`, `textureBindingsAreKeptPerUnit`, `aDeletedTextureIsUnboundOnEveryUnit`, écrits sur `setTexture2D(unit, texture)` (le seul chemin que le cache emprunte ; l'unité active de la façade n'existe plus) |
| **Changement de comportement sous Vulkan, non documenté** : `ResourceManager.isOnRenderThread()` est vrai pendant tout dessin, sous Vulkan aussi (avant : `FacadeMode.isUsable() && OpenGL.hasContext()`, faux sous Vulkan). `runOnGlThread` et l'envoi d'un cube (`ResourceTextureCubeMap.load`) s'exécutent donc **tout de suite, au milieu d'une frame**, au lieu de attendre `updateContext` | Sans danger. (1) Les appelants (`EngineShadow.release`, les rendus de dementia : `destroy`, `release`, `removeFromEnvironment`) ne font que rendre des objets au périphérique : `destroyLater` / `deferDestruction`, qui détruisent après les frames en vol (Vulkan : `frame + 2`) ; la frame ouverte n'est jamais coupée d'un objet qu'elle a enregistré. Un dessin qui utiliserait un objet rendu est refusé par les règles de la frame, comme sous GL où le travail a toujours été immédiat. (2) Un cube envoyé dans la frame est neuf : aucun dessin ne l'a échantillonné, ses six faces sont six régions envoyées une fois, et Vulkan enregistre les envois avant les passes de la frame (`UploadTracker`). Écrit dans les javadocs (`ResourceManager.runOnGlThread`, `isOnRenderThread`, `Resource.runOnGlThread`, `ResourceTextureCubeMap.load`), épinglé par `ResourceDeviceObjectsTest.aWorkAskedInTheMiddleOfAFrameRunsAtOnceAndOnlyGivesObjectsBackToTheDevice` (périphérique nul, frame ouverte) |
| Code mort | `GlStateFlag` (le doc le disait supprimé), les drapeaux, la couleur et la profondeur d'effacement, l'unité active et `getViewportWidth` / `Height` / `getBlendColor` de `GlState` (aucun appelant), `fromGl` de `GlBlendFactor` et de `GlCompareFunc` |
| Docs périmées | `eMapRender/CLAUDE.md` (`ShadowRender` : `EngineShadow`), `ARCHITECTURE.md` (`simple3D` est une ressource de test), `ege/CLAUDE.md` (« ni façade »), `ege/samples/pom.xml` (`-Dexec.skip` : le pom des exemples suit maintenant la politique d'ege, `<skip>false</skip>`, décision Q-R4-25) |
| **Le ban des exemples d'ege ne tournait jamais** (`ege/samples` n'est pas dans le réacteur de la racine) | le `FacadeBanTest` d'ege balaie aussi `samples/src/main` et `samples/src/test` (même chose pour ewol et `ewol/samples`) ; la copie du dossier des exemples est supprimée. Le choix : un test de plus dans un build qui tourne, plutôt qu'un module de plus dans le réacteur (les exemples demandent leurs shaders et un écran) |
| Espaces en fin de ligne (javadoc de `GlState.isEnabled`, `GlStateCache.clipControl`) | retirés (`isEnabled` est parti avec les drapeaux) |
| Causes fausses des baisses du compte de tests (§7, « Suites ») | loader3d −3 : le cliquet de la façade comptait 8 tests, le `FacadeBanTest` en a 5 (et `LwjglImportRatchetTest` reste, 1). ege −2 : **ce ne sont pas les tests des surcharges** (ils ne changent pas le compte de `@Test`) ; la somme est +2 (`ComponentRenderWarningTest`) +1 (le test perdu des constructeurs à deux Uri) +2 (`ShapeGeometryTest`, `ViewShapesTest`) −6 (`DepthGapTest`, parti avec `DepthGap`) −1 (cliquet à 6 tests, ban à 5) |
| `FrameCapture.PENDING` est `static` (une file pour tous les contextes) | **laissé tel quel** (il l'était avant R4.6h, dans `backend3d.FrameCapture`) : une capture demandée est servie par la première frame de n'importe quel contexte qui se ferme. Sans effet tant qu'un seul contexte dessine ; à reprendre si deux fenêtres doivent un jour capturer chacune la sienne |

### R4.6i : les éditeurs sous SDL et Vulkan, les restes (2026-12-09)

Sur `develop` avant le lot : gale `12ed6c8`, ewol `d216630`, ege `55d8d06`, eMapRender `45c542a`, eMapFactory `bec77e8`, eMapFactoryZeroK `29e217a`, dementia `355fbad6`, dans des clones de scratch et un dépôt Maven privé. Dernier sous-lot de R4.6 : trois programmes natifs pour les éditeurs, les éditeurs prouvés sous SDL + GL et sous Vulkan (lavapipe, sans fenêtre), les restes notés « pour R4.6i ».

**1. Les jumeaux natifs d'eMapRender** (`a5167ea` `[FEAT]`). Quatre programmes `#version 450`, construits par `shader-check` et `shader-build` comme les autres : `terrainFlatNative.{vert,frag}` (le remplissage plat), `terrainLinesNative.{vert,frag}` (la grille du terrain), `wireframeOverlayNative.{vert,frag}` (le contour des outils) et `basicPaletteNative.{vert,frag}` (les maillages à palette) ; `terrainFlatLit.glsl` est la lumière que le remplissage et les lignes partagent. Les programmes hérités (`terrainFlat.*`, `wireframeOverlay.*`, `basicPalette.*`) sont **supprimés** : plus aucun programme de dialecte hérité chez les éditeurs, `LegacyReflection` ne leur sert plus (il reste dans gale pour les programmes hérités d'ailleurs). Les natifs suivent la convention des dessinateurs d'ege (vue en set 0 par `gale:view_scene.glsl`, matériau ou palette en set 1, bloc `Draw` et lumières d'`ege:lights.glsl` en set 2, matrice du modèle en constante de poussée, un `varying` par lumière : pas de tableaux entre étages). **Aucun changement d'ege n'a été nécessaire** : `WireframeRenderer` écrit déjà `in_matrixProjection`, `in_matrixView`, `in_matrixTransformation` et `in_lights[i].*` par nom dans le bloc `Draw` du set 2. `EditorProgramsApiTest` (3 tests, périphérique nul) vérifie que les trois programmes se chargent et se lient. Les éditeurs les utilisent par `ApplScene`, `MapProject`, `ToolObjectPlacer` et `DeleteEntityAction` (eMF `8f4933f`, ZK `c101c84`, `[REFACTOR]`).

**Contre-épreuve sous GL (ablation héritée contre natif).** **Aucun écart** : eMF 16 / 16 et ZK 18 / 18 à **0 px** dès le premier essai avec les natifs, donc aucune référence n'a bougé, **aucun recadrage ni réenregistrement** (le dossier de recadrages `~/.cache/claude-r46i-crops/` ne contient que des images de comparaison Vulkan et SDL).

**2. SDL + GL pour les éditeurs.** `tools/editor-reference.sh` (eMF et ZK) accepte `REF_WINDOW=sdl` (ou `--window sdl`) : `-Dgale.window=sdl -Dgale.backend=gl`, un échantillon (la fenêtre GL d'AWT en a un sous Xvfb, SDL en prendrait 4 : `REF_GL_SAMPLES`), le même Xvfb et la même llvmpipe. Deux causes d'écart, **toutes deux dans le dispositif et non dans le dessin**, expliquées et supprimées :

| Constat | Cause | Remède |
|---|---|---|
| `flat`, `welcome` : 5 256 et 12 129 px de la vue | le pointeur de l'X démarre au milieu de l'écran, donc sur la fenêtre : SDL le dit (`EVENT_WINDOW_MOUSE_ENTER`, puis un mouvement) et l'outil dessine son pinceau (un cylindre translucide) où il a entendu le pointeur ; le canevas d'AWT n'entend rien | le pointeur est garé dans le coin de l'écran (`xdotool mousemove 1599 999`, hors de la fenêtre) ; le script exige `xdotool` en mode SDL |
| `guides` : 2 886 px, 124 niveaux (un cône cyan et sa copie miroir, à gauche et à droite de la vue) | SDL dit à la fenêtre, **au démarrage**, une entrée et un mouvement à l'origine de la fenêtre puis une sortie à sa dernière position connue (1199, 1) ; `ToolMapHeight.onEventInput` retient le rayon de n'importe quel événement et dessine son pinceau et ses copies de symétrie là où il a entendu le pointeur (la scène seule porte une symétrie `BOTH` et une caméra où le cône tombe dans la vue) | `SceneWindow` du harnais (`EditorReferenceApplication`) ignore les événements de pointeur du système (`systemEventInput` rend `true`) : **le harnais joue le pointeur lui-même** (`hover`, `click`, ...) par des appels directs aux outils, que cela ne touche pas ; sous AWT il n'y en avait aucun, rien ne change |

Résultat : **eMF 16 / 16 et ZK 18 / 18 à 0 px sous SDL + GL**, contre les mêmes références qu'AWT. (Le comportement de l'outil qui garde son pinceau après une sortie du pointeur est celui de l'éditeur depuis toujours : il n'est pas touché ici.)

**3. Vulkan pour les éditeurs.** `tools/editor-reference.sh compare --backend vulkan` : `-Dgale.backend=vulkan -Dgale.window=headless` sur lavapipe seule (`VK_DRIVER_FILES`, pas de GPU, ni X ni bus de session), chaque scène **avec** `-Dgale.debug=true` (couche de validation et sa synchronisation : **0 message** exigé, de l'instance à sa destruction) puis **sans** (le même fichier, à l'octet), comparée à sa référence OpenGL région par région sur les canaux de couleur : la vue 3D (pixels, niveaux, histogramme) et le reste, l'interface d'ewol (histogramme de plafonds). Le canal alpha n'est pas comparé (la fenêtre OpenGL n'en a pas, celle de Vulkan garde ce que le 3D y écrit ; le nombre de pixels sous 255 est borné à part, `VULKAN_ALPHA_`). Les bornes sont **les comptes exacts** de cette construction de Mesa (`VULKAN_DRIFT 0`), les mêmes à la deuxième exécution, déposées dans le script avec leurs causes (`VULKAN_VIEW_*`, `VULKAN_REST_*`, `VULKAN_ALPHA_*`). `selftest` vérifie l'arithmétique des bornes sur des images synthétiques (9 cas).

Résultat : eMF **16 scènes** (80 PASS : par scène, deux dessins, deux comparaisons, l'alpha, l'égalité à l'octet) et ZK **18 scènes** (90 PASS), **0 message de validation**, débogage ou non à l'octet, deux exécutions aux mêmes comptes. Bornes de la vue (pixels / niveaux le plus fort / dont au moins 2 niveaux), eMF : `flat` 155 / 247 / 153 ; `textured` 35 528 / 247 / 155 ; `water` 51 540 / 54 / 29 ; `height_brush` 11 969 / 10 / 575 ; `height_ramp` 6 863 / 63 / 61 ; `height_polygon` 68 098 / 247 / 169 ; `height_path` 19 051 / 247 / 201 ; `markers` 17 737 / 207 / 1 103 ; `paint` 2 705 / 3 / 1 ; `objects` 24 / 89 / 4 ; `guides` 14 105 / 255 / 5 528 ; `welcome` 5 761 / 4 / 1 451 ; `height_ramp_water` 45 222 / 63 / 323 ; `normals` 9 894 / 219 / 2 870 ; `normals_water` 65 156 / 161 / 2 902 ; `mirrors` 48 534 / 247 / 1 636. ZK ajoute `spots` (19 313 / 63 / 1 034) et `startbox` (3 579 / 247 / 96) ; ses autres scènes ont les mêmes comptes qu'eMF, sauf `height_ramp_water` (41 427 / 63 / 492) et `welcome` (4 448 / 4 / 1 336). **Le reste de la fenêtre** (l'interface) : 1 à 10 pixels à 1 niveau par scène (24 pour `welcome`), aucun à 2 niveaux : les bords des glyphes, comme `ui-reference-vulkan.sh` d'ewol.

Les écarts sont de deux sortes, que les niveaux séparent. **Les lignes fines** (la grille, les normales, les guides et les copies miroir, les contours et aides des outils, les plaques des marqueurs) : des pixels isolés jusqu'à 255 niveaux, de part et d'autre de la ligne en nombre égal : la règle de rastérisation d'un segment diffère entre llvmpipe (OpenGL) et lavapipe (Vulkan) ; une ligne qui a bougé ou disparu coûterait des centaines de pixels de plus. **Les mélanges et les textures** (les formes translucides à 30 %, l'eau, le terrain texturé, le flou derrière la fenêtre d'accueil) : 1 niveau, quelques-uns à 2 ou 3 : un arrondi du mélange ou de l'échantillonnage, sur toute la forme. Les crops (référence | Vulkan | différence ×8) sont dans `~/.cache/claude-r46i-crops/` (`vk-flat-grid.png`, `vkdiff-guides.png`, `vkdiff-markers.png`). Les trois programmes natifs tournent donc sous Vulkan : le terrain plat, ses lignes, le contour des outils et les maillages à palette sont dessinés par l'API sur lavapipe, validation comprise ; le terrain texturé de ZK et l'eau (non vérifiables sans fenêtre en R4.6c) le sont aussi.

**4. Les restes « pour R4.6i ».**

| Reste | Fait |
|---|---|
| `ViewPass.suspend()` (ege), déprécié « pour un dessinateur de la façade » | ege `c5f9f95` `[CLEAN]` : supprimé avec ses tests, `beginPass` simplifié, `CLAUDE.md` d'ege à jour (le `suspend()` de `RENDER_R4.md` §8.8 est de l'histoire) |
| capsule à moins de 2 latitudes (sommets NaN, `evenLats` à 0) | ege `8ea73da` `[FIX]` (commit à part) : `ShapeGeometry` lève `IllegalArgumentException` ; `ShapeGeometryTest` n'écarte plus ce cas par une boucle mais le teste (refus) |
| `foreignFramebuffer` de `GlRenderPass` | gale `024b36b` `[REFACTOR]` : `GlTexture` sait `isWindow()` au lieu de porter un numéro de framebuffer, le framebuffer de la fenêtre est le 0, un autre est celui du périphérique ; `foreignFramebuffer`, `sameFramebuffer` et le contrôle « les vues viennent d'un seul framebuffer » partent ; `gl-device-check.sh`, `render-api-check.sh` (GL, `--window sdl`, `--backend vulkan`) passent |
| `SHADER_LINT.md` | rapport généré, périmé (il citait des modules disparus) : régénéré par `tools/shader-lint.sh` (R4.6i, corrections) ; il ne fait rien échouer |

**5. Filets, tous à 0 px sous GL** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, bibliothèques de ce lot installées dans le dépôt privé, gale `024b36b` compris) : ewol `ui-reference.sh` **24 / 24** ; ege `scene-check.sh` **6 / 6**, avec `widgetoff` (0 px) et « widgetoff contre widget » 137 px pour 150, inchangé ; dementia `reference-images.sh` **9 / 9** ; eMF **16 / 16** ; ZK **18 / 18**. **Rien n'a bougé** : aucun recadrage, aucun réenregistrement ; ce sont les mêmes pixels qu'avant le lot.

**6. Suites** (chacune une fois, `lourd`, en arrière-plan) : eMapRender **91** (88 avant : les trois tests des programmes), ege **347** (la capsule et `suspend` : un test de refus de plus, deux de moins), gale **776** (1 ignoré), eMapFactory **61**, eMapFactoryZeroK **52** ; 0 échec. ewol et dementia ne sont pas touchés (leurs filets d'images ci-dessus).

**7. État final de R4.6 : terminé.**
- **Façade** : `backend3d`, `GlInterop`, `FacadeMode`, la restitution et les ressources héritées n'existent plus (R4.6h) ; chaque module a un `FacadeBanTest` (gale, ewol, ege et ses exemples, dementia, eMapRender, loader3d, eMapFactory, eMapFactoryZeroK) qui échoue si un nom revient ; **plus aucun cliquet de façade** (tous finis à 0, supprimés avec ce qu'ils comptaient).
- **LWJGL** : `org.lwjgl` n'est importé que dans `gale/render/gl` (`RenderApiLwjglRatchetTest` balaie tout gale hors de ce paquet) ; aucun autre module n'en importe.
- **Programmes** : les éditeurs ne chargent plus de programme de dialecte hérité ; `LegacyReflection` reste dans gale pour d'autres appelants, nommés au §2.8 (références et essais de gale et d'ege, aucune application).
- **Éditeurs** : dessinent par l'API de rendu ; prouvés sous AWT + GL (références commises), SDL + GL (0 px) et Vulkan sur lavapipe (bornes exactes, 0 message). **Leur lancement par défaut reste AWT + GL** (Q-R4-21 (a)) : le basculer est une décision de l'utilisatrice après essai à la main, comme S1.6 pour le jeu.
- **Reste hors R4.6** : S1.7 (basculer le jeu sous SDL, `SDL_S1.md`), R6.10 (attend R4 et S1), AWT + Vulkan (JAWT par FFM, seulement si les éditeurs devaient quitter GL).

**Commits.**

| Dépôt | Commits |
|---|---|
| ege | `8ea73da` `[FIX]` capsule ; `c5f9f95` `[CLEAN]` `ViewPass.suspend` |
| gale | `024b36b` `[REFACTOR]` `GlRenderPass` sans framebuffer étranger ; ce `[DOC]` |
| eMapRender | `a5167ea` `[FEAT]` les natifs des éditeurs, les hérités partent |
| eMapFactory, eMapFactoryZeroK | `8f4933f` / `c101c84` `[REFACTOR]` les éditeurs sur les natifs ; `358074d` / `5602f88` `[TEST]` `editor-reference.sh --window sdl` et `--backend vulkan` |

### R4.6i : corrections (2026-12-09)

Relecture de R4.6i : un risque et des restes, chacun dans son commit. Même méthode que le lot (clones de scratch sur `develop`, dépôt Maven privé, `lourd`, Xvfb à soi, Vulkan sur lavapipe seulement).

| Constat | Correction |
|---|---|
| **Risque : l'entrée du pointeur sous SDL disait `(0, 0)`.** `SdlInput.enter()` envoyait son curseur, le zéro du départ jusqu'à la première motion : au démarrage `ToolMapHeight` dessinait son pinceau (et ses copies en miroir) à l'origine de la fenêtre, ou à la position de la sortie. AWT (`mouseEntered`) donne la position réelle. | gale `fd1a073` `[FIX]` : `SdlWindow` lit la position que SDL garde (`SDL_GetMouseFocus`, puis `SDL_GetMouseState` : coordonnées de la fenêtre, converties comme une motion) et la passe à `SdlInput.enter(x, y)`. Sans position (la fenêtre n'a pas le focus de la souris), `enter()` envoie la dernière position vue, **et rien avant la première motion** ; `leave()` de même (aucune sortie d'un pointeur jamais vu). Sous la saisie, rien, comme avant. Tests : 3 de plus dans `SdlInputTest` (position réelle, rien avant la première motion, rien sous la saisie) et deux étapes de `SdlInputRun` sur le vrai SDL (`SDL_WarpMouseInWindow` : l'entrée traitée avant la motion qui suit donne la position de SDL, pas la dernière motion vue). |
| Autres chemins qui pouvaient donner un curseur périmé ou nul | Aucun : le curseur n'est lu que par `button` (qui le pose), `wheel` (qui le pose), la perte du focus (qui relâche des boutons enfoncés, donc vus), et `enter` / `leave` (corrigés). Le gain du focus, la saisie et son relâchement ne l'envoient pas (la motion qui suit le relâchement est la position de SDL : elle pose le curseur, comme avant) ; « fenêtre montrée » n'envoie aucun événement de pointeur. |
| **Parité AWT / SDL** de `enter` et `leave` | Même comportement : l'entrée est à la position réelle du pointeur (AWT : `e.getX()`, SDL : l'état de la souris), rien sous la saisie, et le pinceau n'est pas masqué à la sortie dans les deux cas (`ToolMapHeight` ne traite pas `leave` ; ewol efface seulement le survol, `hoverClear`) : le comportement d'AWT est repris tel quel. Reste une nuance : la sortie d'AWT donne le point où le pointeur est sorti, celle de SDL la dernière motion vue. |
| `sdl-x11-input-check.sh` : deux étapes du pointeur en échec depuis `fd1a073` (l'entrée attendue à la dernière position vue, `319, 1`, reçue à la position réelle) | **Le filet encodait l'ancien comportement, le code avait raison** : l'entrée à la dernière position vue est périmée (le bord par où le pointeur est sorti) et ewol survole ce qu'il y a dessous ; la position réelle est la parité d'AWT et la garantie du pinceau. Le filet attend l'entrée à la position réelle (`100, 160` ; `50, 190`), et l'étape attend la première motion (`sleep`) : l'entrée est traitée avec l'état de SDL **à ce moment**, que deux `mousemove` d'un seul `xdotool` feraient passer à la position finale (course). La sortie reste à la dernière position vue. Même échec sous GL et Vulkan, avant R5 (gale `04bff4f`). Garantie du pinceau revérifiée (copie de scratch de `height_brush` sans l'override ni le pointeur scripté, X posé par `xdotool` dans la fenêtre avant le lancement) : `enter`, `move`, `move` tous à la position réelle (ici `60, 350`, la fenêtre faisant alors 800 x 600), jamais `(0, 0)`, rayon sur le terrain posé, pinceau dessiné près du pointeur ; pointeur hors de la fenêtre : aucun événement, aucun pinceau. |
| `SHADER_LINT.md` périmé (8 shaders d'eMapRender supprimés, 2 d'eMF et de ZK) | gale `2baf25f` `[DOC]` : régénéré par `tools/shader-lint.sh` après la suppression des `basic.*` (17 shaders hérités : ege 8, gale 9) ; la note « non régénéré » est retirée |
| `basic.vert` / `basic.frag` (`#version 400`) d'eMF et de ZK | eMF `d30b726` et ZK `8f6750e` `[CLEAN]` : cherchés partout (Java, Uri `DATA`, scripts, docs, tests, les deux modules et tous les clones) : aucun appelant (les images du dossier `data` sont lues par chemin, pas ces deux fichiers) ; supprimés |
| `LegacyReflection` : « peut partir dans un lot à part » contre « reste pour d'autres appelants » | **Il reste, et le §2.8 nomme ses appelants** (gale `7695386` `[DOC]`) : la référence GL de `RenderApiCheck`, `GlDeviceSmoke`, `VkPipelineChecks` et le mode hérité de `scene-check.sh` d'ege ; tous des références et des essais, aucune application. La supprimer demande de supprimer d'abord ces modes hérités : hors de ce lot. |
| Commentaire du `pom.xml` d'eMapRender (deux natifs cités, tous les `#version 450` sont construits) | eMapRender `413b9c2` `[DOC]` |
| Commentaire de `EditorReferenceApplication` (SDL « à l'origine de la fenêtre ») devenu faux | eMF `37f56e8` et ZK `24dd61d` `[DOC]` |

**Preuve.** Au démarrage, **sans** le `systemEventInput` du dispositif (une copie de scratch de la scène `height_brush`, sans l'override et sans le déplacement scripté du pointeur), l'éditeur eMF dans une fenêtre SDL sur un Xvfb à soi, le pointeur de X mis par `xdotool` dans la fenêtre avant le lancement : avec l'ancien gale, la fenêtre reçoit `enter (0,0)`, `move (0,0)`, puis `move` à la vraie position (le pinceau passe par l'origine) ; avec le nouveau, `enter`, `move` et `move` sont tous à `(300, 350)`, la position réelle. L'image finale est la même, avec le pinceau sous le pointeur (191 x 218 pixels de différence avec le pointeur garé hors de la fenêtre, autour du pointeur) ; pointeur hors de la fenêtre : aucun événement, aucun pinceau. Les filets, tous à **0 px** : `render-api-check.sh --window sdl` passe ; dementia `REF_WINDOW=sdl` 9 / 9 ; eMF et ZK `editor-reference.sh` en SDL 16 / 16 et 18 / 18 ; sous GL ewol 24 / 24, ege 6 / 6 (et `widgetoff`), dementia 9 / 9, eMF 16 / 16, ZK 18 / 18. Aucune référence n'a bougé. Suites (une fois chacune) : gale 779 (776 + 3 ; 4 ignorés par des hypothèses : 3 de `GaleApplicationBeforeRunTest` (un contexte laissé par un autre test) et 1 d'`AwtIdentityTest` (sans écran)), eMapFactory 61, eMapFactoryZeroK 52, eMapRender 92 ; 0 échec.
