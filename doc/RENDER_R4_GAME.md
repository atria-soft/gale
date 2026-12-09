# Lot R4, suite : eMapRender (R4.4) et dementia (R4.5) sur l'API de rendu

Date : 2026-12-05. Document de conception, à relire **avant tout code**. Il prolonge `RENDER_R4.md` (R4.1 et R4.3, faits) pour
eMapRender (R4.4) et dementia (R4.5). Ce que `RENDER_R4.md` décide ou constate n'est pas rediscuté : graphe de passes dans ege
(Q-R4-1), un seul point de conversion vers [0, 1] et son arrondi accepté (Q-R4-2, faits 8.7 et 8.9), loader3d décrit et ege
construit (Q-R4-3), `scene-check` (Q-R4-4) ; pas de repli de la façade là où elle ne tourne pas ; textures demandées tôt et
redemandées ; `renderAhead` et `renderView` par paire, `renderAfter` par le propriétaire de la vue ; une restitution par passe de
l'API fermée (8.8) ; comptes de pixels exacts (8.7) ; jamais le `cp.txt` partagé de dementia (8.9). Les chemins `module/…:ligne`
renvoient à `develop` au 2026-12-05 : gale `6ad95cf`, ege `4156447`, eMapRender `994aa6f`, dementia `b1278a63`, eMapFactory
`01e9052`, eMapFactoryZeroK `4c3163d`.

> **Historique (R4.6h, 2026-12-08)** : la façade `OpenGL`, `GlInterop` et les ressources héritées dont ce document parle sont supprimées (`RENDER_R4_EDITORS.md` §7).

**Pourquoi un fichier à part.** `RENDER_R4.md` a 760 lignes, plus que l'outil de lecture n'en rend d'un coup, et ses faits (§8)
grandissent encore : R4.3h y écrit pendant que ce texte s'écrit, en fin de fichier, là où un §9 et un §10 iraient ; deux sessions qui
ajoutent en fin de fichier se gênent à chaque rebase. Ici : la conception de R4.4 et R4.5, puis leurs faits (§9). R4.2 (ewol) et
R4.6 (éditeurs) pourront faire de même.

## 0. En bref

- **Inventaire** : eMapRender 5 `OpenGL.` / 0 `GlInterop.` (son plafond, sans troisième compteur), 10 shaders hérités, aucun natif ;
  dementia **157 / 0** dans 10 fichiers (`InsetRenderer` 53, `CombatRenderer` 23, `TreeRenderer` 17, `GameSceneWidget` 15,
  `LabView` 15, `UnderwaterView` 12, `ObstacleRenderer` 8, `LabPainter` 6, `LitMeshRenderer` 6, `GlPrograms` 2), plus ce que le
  cliquet ne voit pas : 36 imports de `gale.backend3d`, environ 49 appels d'uniforms par nom, `ResourceColored3DObject` dans 4
  fichiers, deux lanceurs d'ombre de la façade ; 8 shaders hérités (surface, terrain, lampPalette, impostor) et 5 natifs (ciel,
  brouillard).
- **Deux faits qui changent le plan.** (1) Le terrain du jeu n'est pas celui d'eMapRender : dementia donne ses propres shaders
  (`terrainShaders`, `SkyScene:44-45`) ; le `terrain.*` d'eMapRender n'a aucun utilisateur à l'exécution. (2) Les trois shaders
  éclairés de dementia (terrain, surface, lampPalette) partagent un bloc « Surface light » que dementia pose **une fois par frame
  sur le programme** de la façade, partagé par le cache de gale (`SkyScene.ProgramShading`, `ShadingUniforms`) ; sous l'API un
  programme n'a plus d'état : ces valeurs vont dans le `Draw` de chaque dessin, par un mécanisme d'ege que R4.4a ajoute
  (`DrawExtras`, §2.1). C'est aussi ce qui lève le refus de `lampPalette` (« uniforms inconnus », `RENDER_R4.md` 8.4).
- **eMapRender (R4.4)** : terrain et maillages texturés par le `MeshDrawer` d'ege (set 0, `ege:lights.glsl` avec la portée, set 2,
  push constants), jumeaux natifs, le terrain lanceur de l'API ; repli de la façade sous GL pour un programme que l'API refuse (le
  terrain de dementia jusqu'à R4.5c) ; `WaterPlane`, dessiné par les seuls éditeurs dans leur `onDrawScene`, attend R4.6.
- **dementia (R4.5)** : la frame décrite par des `SceneView` (vue principale, vignettes, arme), toute la 3D dans les passes de l'API ;
  le brouillard reste une passe de dementia, et ce qui passe sur l'image (traits, arme, voile sous l'eau) entre dans sa passe ; ne
  restent à la façade que les appels qui rendent à ewol son état, jusqu'à R4.2.
- **Pixels** : R4.4 et les sous-lots de structure gardent les 6 scènes à 0 px ; ceux qui passent des surfaces à l'API (R4.5c surtout)
  changeront des pixels aux contacts et aux faces confondues, par l'arrondi [0, 1] déjà accepté pour ege. La règle est à trancher
  **avant** (Q-R4-6).
- **Vulkan** : la première configuration est un banc 3D de dementia sans ewol (`dementia/tools/scene-bench.sh --backend vulkan`,
  lavapipe, sans fenêtre), à la fin de R4.5 (Q-R4-8) ; les 6 images sous Vulkan attendent en plus R4.2 ; la partie complète, S1.
- **Sous-lots** : R4.4a (ege), R4.4b (eMapRender), R4.5a à R4.5f (dementia). Questions Q-R4-6 à Q-R4-10 (§8).

## 1. Inventaire (develop, 2026-12-05)

### 1.1 Compteurs

| Module | `OpenGL.` (cliquet) | `GlInterop.` | imports `gale.backend3d` (non comptés) | uniforms par nom de `ResourceProgram` (non comptés) | `ResourceColored3DObject` | shaders hérités / natifs |
|---|---|---|---|---|---|---|
| eMapRender | **5** (plafond 5) | 0 | 3 (`OpenGL` ×2, `OpenGL.RenderMode`) | 17 sites (7 `getUniform` dans une boucle sur 8 lumières, soit 59 recherches ; 10 `uniformFloat` / `uniformInt`) | 1 (`WaterPlane`) | 10 / 0 |
| dementia | **157** (plafond 157) | 0 | 36 (`OpenGL` 10, `Flag` 8, `RenderMode` 5, `VertexArray` 3, `BlendFactor` 3, `PixelRect` 2, `Usage` 2, `TextureFormat`, `ProgramStatus`, `FrameCapture`) | ≈ 49 (`ShadingUniforms` 18, `LitMeshRenderer` 12, `ObstacleRenderer` 12, `TreeRenderer` 5, `GlPrograms` 1, `SkyScene` 1) | 4 fichiers (`CombatRenderer`, `InsetRenderer`, `UnderwaterView`, `LabPainter` ; `LabView` l'appelle) | 8 / 5 |
| eMapFactory, ZeroK | 2 chacun (`BillboardText3D:77` `getCameraMatrix`, `ToolMapHeight:1489` (`:1490` dans ZeroK) `blendFuncAuto`) | 0 | 2 | — | leurs outils (R4.6) | — |

- **Cliquet d'eMapRender** : `FacadeRatchetTest:28-31` (`OPENGL_CEILING = 5`, `GL_INTEROP_CEILING = 0`), commentaires, chaînes et
  imports retirés ; pas de troisième compteur (il entre en R4.4b, comme dans loader3d et ege).
- **Cliquet de dementia** : `FacadeRatchetTest:42`, `:49` (157 / 0 ; règle `:99-101`, `:139-143`). `OpenGL.ClearFlag.x` compte deux
  fois sur une ligne (`InsetRenderer:383`, `:384`, `:409`). Les types imbriqués employés sans préfixe (`Flag.`, `RenderMode.`,
  `Usage.`, `BlendFactor.`, `VertexArray.`) font 66 usages non comptés (`InsetRenderer` 20, `CombatRenderer` 12, `TreeRenderer` 9,
  `LitMeshRenderer` 7, `LabView` 5, `LabPainter` 4, `GameSceneWidget` 3, `UnderwaterView` 3, `ObstacleRenderer` 3).
  `PixelRect` et `FrameCapture` vivent dans `backend3d` sans être la façade : ils restent.

### 1.2 eMapRender

| Fichier | Façade et usages cachés | Ce que c'est | Sous-lot |
|---|---|---|---|
| `components/ComponentRenderTerrain.java` | 4 `OpenGL.` (`:173-174` cartes d'ombre liées par nom GL depuis l'unité 2, `:179` unité 0, `:183` `updateAllFlags`) ; `ResourceProgram` (`:67`, `:100`) et ses uniforms (`:194-262`) ; `ShadowRender` d'ege (`:154-168`) avec `EngineShadow.getActiveShadowCount` (`:162`), `getLightSpaceMatrix(0)` comme clé de changement (`:164`), `getShadowTextureId(i)` (`:173-174`) | dessin d'un tronçon : programme donné par l'appelant (défaut `terrain.*`, `MapSceneBuilder:59-60`), lumières du tronçon (`TerrainLights.select`, ≤ 8 : `sendSuns:207-216`, `sendLocalLights:223-248`, `sendLight:250-263`), ambiance (`TerrainLights.DEFAULT_AMBIENT`, `:116`), ombres | R4.4b |
| `components/ComponentRenderMeshTextured.java` | 1 (`:91` `updateAllFlags`) ; `ResourceProgram.create` (`:34`) ; `LightRender` et `ShadowRender` d'ege (`:65-66`) | maillages du mode `TEXTURE` (`TerrainChunk`, `TerrainMeshBuilder`, `basicTextured.*`), dessinés `:93` | R4.4b |
| `components/ComponentTerrainGeometry.java` | 0 (import de `OpenGL.RenderMode`) ; `ResourceVirtualArrayObject` (`:39-44`, `:86-117`, `:74-76`) | VAO d'un tronçon **sans index** (positions 0, normales 2, couleurs 3 en `vec4`), `TRIANGLE` (`:103`) ; **lanceur d'ombre de la façade** (`:31`, `renderShadowDepth()` `:110-118`), enregistré par `MapScene.setTerrainCastsShadow` (`MapScene:120-140`), coupé par défaut, coupé dans dementia | R4.4b |
| `rendering/WaterPlane.java` | `ResourceColored3DObject` (`:18`, `:50`) | plan d'eau des éditeurs, dans leur `onDrawScene` (`eMapFactory/ApplScene:474`) | R4.6 |
| `components/ComponentTerrainTexture.java` | `ResourceTexture2` (`:18-31`) | texture du mode `TEXTURE` | lue par R4.4b |

13 tests, tous sans écran (`FacadeRatchetTest`, `LwjglImportRatchetTest`, et ceux de `builder/` et `components/` : géométrie,
bornes, lumières par tronçon, assemblage du shader du terrain). `eMapRender/CLAUDE.md` : dépendances emap, ege, loader3d, gale,
slf4j, pas d'ewol ; lumières du terrain choisies par tronçon, jamais par `LightRender` ; ni ombre ni lumière locale pour `terrainFlat`
et `ComponentRenderMeshTextured`.

### 1.3 Les shaders d'eMapRender

Tous en `#version 400 core`, aucun jumeau natif.

| Shaders | Dessinés à l'exécution par | Remarques | Sort |
|---|---|---|---|
| `terrain.vert/.frag` | **personne** : défaut de `MapSceneBuilder`, que dementia remplace par les siens ; les éditeurs n'ont pas de `ComponentRenderTerrain` ; seuls `buildFrom` et les tests (`MapSceneTest`, `TerrainShaderAssemblyTest`) | `#include "shadow/csm.glsl"` **sans préfixe** (`terrain.frag:57`) ; `struct Light` avec `range` (la portée), là où ege a `radius` (la taille de la source) | jumeau natif devenu le défaut, l'hérité supprimé (R4.4b) |
| `basicTextured.*` | `ComponentRenderMeshTextured` : mode texturé des éditeurs (`MapSceneBuilder.createTexturedChunkEntities`, `eMapFactory/ApplScene:145`) ; dementia si une de ses cartes est en `TEXTURE` (à vérifier en R4.4b) | lumières, `in_textureBase` | jumeau natif (R4.4b) |
| `terrainFlat.*` | `ComponentRenderMeshFlatColor` d'ege (éditeurs) et `WireframeRenderer` : **déjà par l'API**, programme hérité compilé par le périphérique GL (8.4) | | R4.6 |
| `basicPalette.*` | `ComponentRenderMeshPalette` d'ege pour les objets des éditeurs (`ToolObjectPlacer:86`, `MapProject:451`, `DeleteEntityAction:40`) | | R4.6 |
| `wireframeOverlay.*` | surcouche de `WireframeRenderer` (pilote 4) | | R4.6 |

### 1.4 dementia : la façade, fichier par fichier

| Fichier | `OpenGL.` | Ce que ces appels font | Sous-lot |
|---|---|---|---|
| `render/inset/InsetRenderer.java` | 53 | état sauvé et rendu autour des vignettes (`:208-263`) ; ciel et brouillard hors écran (`:370-385`) ; drapeaux de la scène (`:393-409`) ; engines appelés un à un avec la pile de matrices (`EngineSkybox`, `EngineRender` : `ENGINE_TYPES:93`, `drawScene:439-460`) ; repères translucides (`:479-490`, `CONSTANT_ALPHA`, sans profondeur) | R4.5a (vues), R4.5e (le reste) |
| `render/CombatRenderer.java` | 23 | décalques opaques sous `polygonOffset(-1, -2)` (`drawDecals:2227-2236`, `DECAL_OFFSET_*:272-273`) ; lueurs par groupe (`drawGlow:2243-2268` : `CONSTANT_ALPHA`, `blendColor`, jamais d'écriture de profondeur, test coupé pour les éclairs à la première personne `:2161`) ; mélange rendu (`:961-963`, `:2287-2289`) ; matrice de la lunette (`:833-841`) ; profondeur effacée avant l'arme (`:2311`) | R4.5c (décalques), R4.5d |
| `render/TreeRenderer.java` | 17 | atlas des imposteurs (`:212-223`), tampon des imposteurs (`:455`), passes éclairée et imposteurs (`:470-489`, mélange coupé), frustum et matrices lus dans la pile (`:471`, `:481-482`), texture rendue (`:524`) | R4.5c |
| `scene/GameSceneWidget.java` | 15 | caméra, projection, viewport (`:469-493`) ; test de profondeur (`:509`) ; projection du brouillard (`:529`) ; profondeur coupée, effacée, pile rendue (`:540-543`) ; mélange rendu à ewol (`:548-549`) ; viewport d'ewol lu (`:648`) | R4.5a ; le rendu à ewol : R4.2 |
| `lab/LabView.java` (labo de carte) | 15 | caméra (`:363`), pile et viewport (`:379-381`), drapeaux (`:394-401`), profondeur coupée, effacée, pile (`:415-418`), mélange (`:425-426`) | R4.5e ; le rendu à ewol : R4.2 |
| `render/UnderwaterView.java` | 12 | voile plein écran par `ResourceColored3DObject` : matrices, identité, `ALPHA`, sans profondeur (`:90-102`) | R4.5d |
| `render/ObstacleRenderer.java` | 8 | mélange coupé puis rendu (`:309`, `:325-326`), matrices lues (`:311-313`), `updateAllFlags` et `drawElements` (`:332-335`) ; VAO (`:80-84`, `:171-179`, `:330`) ; `ShadowRender` (`:79`, `:168`, `:316-323`) | R4.5c |
| `lab/LabPainter.java` | 6 | surcouche translucide du labo de carte (`CONSTANT_ALPHA` par couleur, test de profondeur, `:32-46`) | R4.5e |
| `render/LitMeshRenderer.java` | 6 | envois (`:104`, `:343`), matrices lues (`:329-331`), `updateAllFlags` (`:337`) ; `VertexArray` (`:102-221`, `:297`, `:354`) ; `ShadowRender` (`:101`, `:213`) | R4.5c |
| `render/GlPrograms.java` | 2 | `programStatus(currentProgram())`, un diagnostic | part avec le dernier `ResourceProgram` (R4.5c) |

Les lanceurs `render/TreeShadowCaster.java` et `render/ObstacleShadowCaster.java` n'ont qu'un import de `OpenGL.RenderMode` (non
compté ; `RenderMode.TRIANGLE` à `:44`) et dessinent par la façade (`VertexArray.drawArrays`, `ResourceVirtualArrayObject`
`:19-44`) : R4.5b. Les 17 autres fichiers où `OpenGL.` apparaît (`TerrainQuery:11`, `ZoomView:35`, `SmokeFogCells:14`…) ne l'ont
qu'en commentaire.

### 1.5 dementia : les shaders

| Shaders (`dementia/data/…`) | Dessinés par | Includes, uniforms | Portage |
|---|---|---|---|
| `terrain.vert/.frag` (400) | `ComponentRenderTerrain` d'eMapRender, programme `SkyScene.TERRAIN_*` (`GameScene:169`, `MainMenuWindow:554`, `LabScene:78`) | **aucune include** (les uniforms de `csm.glsl` déclarés en clair) ; bloc « Surface light » (`in_toLight` … `in_bodyLift`, `in_surfaceSet`) ; `Light.range` ; 4 varyings | R4.5c : set 0, `ege:shadow/csm_view.glsl`, `ege:lights.glsl`, le bloc dans `Draw` |
| `surface.vert/.frag` (400) | `LitMeshRenderer:192-193`, `ObstacleRenderer:140-141`, par `ShaderAssembler` d'ege | `#include "shadow/csm.glsl"` sans préfixe (`:24`) ; bloc « Surface light » ; 5 varyings | R4.5c |
| `lampPalette.vert/.frag` (400) | `ComponentRenderMeshPalette` d'ege (`LampEntities:51-52`, `:112`) ; bloc posé par `SkyScene:48`, `:156` | include sans préfixe (`:37`) ; bloc « Surface light » plus `in_body`, `in_heldLight`, `in_dynamicCount`, `DynamicLight in_dynamic[]` ; **varyings en tableaux** (`io_toLightVector[8]`, `io_fragPosLightSpace[12]`) ; refusé par `MeshDrawer.refusal()` (`MeshDrawer:464-470`), donc dessiné par la façade | R4.5c, §3.4 |
| `impostor.vert/.frag` (400) | `TreeRenderer:133`, `:480-485` (`ResourceProgram.create`, sans assembleur) | 2 / 2 uniforms ; `discard` (découpe alpha) | R4.5c, mécanique (`terminateInvocation`) |
| `sky/sky.*`, `fog/fogComposite.*`, `fog/fogCopy.frag` (450) | `SkyRenderer`, `FogRenderer` | natifs (R2.9, pilote 3), `Draw` au set 2 | rien |

Le bloc « Surface light » est copié mot pour mot dans `surface.frag`, `terrain.frag` et `lampPalette.frag` ; `ShaderResourcesTest`
compare les copies et épingle les expressions, que `SurfaceLight` reproduit sur le CPU pour `NightReadabilityTest` (lisibilité de
nuit, une règle d'équité). Le portage change les **déclarations** (uniforms libres → membres du `Draw`), jamais une expression.
Aucune variable que dementia pose ne manque à son shader ; le pom a `shader-check` (`validate`, `:216-240`) et `shader-build`
(`compile`, `:241-263`).

### 1.6 Mélange et profondeur, dessin par dessin

| Dessin | Mélange | Profondeur | Lit |
|---|---|---|---|
| ciel (`SkyRenderer:180`, API) | opaque | coupée | — |
| terrain, obstacles, arbres, maillages éclairés | coupé par chaque dessinateur de dementia ; celui laissé par ewol pour le terrain et les lampes (à mesurer) | test, écriture | — ; `impostor.frag` découpe par `discard` |
| décalques (`CombatRenderer:2227`) | coupé | test, écriture, `polygonOffset(-1, -2)` | — |
| lueurs du combat (traits, éclairs, rayons, flammes) | `CONSTANT_ALPHA` par groupe, `blendColor(0, 0, 0, a)` | test (sauf éclairs à la première personne), jamais d'écriture | la profondeur, par le test |
| brouillard (API) | opaque | `ALWAYS`, écriture (`gl_FragDepth`) | couleur et profondeur résolues, hauteurs |
| voile sous l'eau | `ALPHA` | coupée | — |
| repères des vignettes | `CONSTANT_ALPHA` | coupée | — |
| surcouche du labo de carte | `CONSTANT_ALPHA` | test | — |

Aucun dessin additif. gale a déjà ce qu'il faut : `BlendState.CONSTANT_ALPHA` (« CombatRenderer fades »),
`RenderPassEncoder.setBlendConstant`, `clearDepth(rect, profondeur)` dans une passe (l'arme), `DepthBias(constant, pente, clamp)`.

### 1.7 La frame d'aujourd'hui (`GameSceneWidget.onDraw:465-551`)

1. Sans pixel : ciel de la frame, brouillard préparé (`:627-656`, 4 échantillons si l'antialiasing), cascades qui suivent la vue
   (`SunShadows.follow`), niveaux de détail des arbres (`prepareObstacles`, `ObstacleRenderer:295`).
2. `env.renderShadowMaps("default")` (`:485`) : passes `AHEAD` de l'API ; les lanceurs de dementia y dessinent par la façade.
3. La vue : `SceneTarget.openPass` (brouillard : hors écran, MSAA résolue à la fermeture, `SceneTarget:241`) ou, sans brouillard,
   `clearFacadeView` + `ViewPass.open` sur la fenêtre. Dedans : ciel par l'API, `handToFacade()`, `env.render(20, "default")`
   (terrain d'eMapRender, lampes : façade), `combatRenderer.beginFrame` (les formes de la frame, partagées avec les vignettes),
   arbres puis obstacles et détails, passe monde du combat (corps, décors, objets, décalques, lueurs), tout par la façade **dans** la
   passe.
4. Après la vue : `FogRenderer.composite` (`:529`, une passe de l'API sur la fenêtre au rectangle de la vue : une passe `AFTER`
   faite à la main, `env.renderAfter` n'est pas appelé) ; puis, par la façade, sur la fenêtre, **hors de toute passe** :
   `renderOverlay` (traits translucides, arme, ampoules, fondus par le brouillard) et le voile sous l'eau.
5. Profondeur coupée et effacée, pile rendue, HUD par ewol (`HudRenderer`, `CompositingGC` / `CompositingText`), mélange rendu à
   ewol, puis les vignettes (`drawInsets`) et leur HUD (`:595`).

**Vignettes** (`InsetRenderer:205`, champ de tir seulement) : côté et dessus. Chacune dans sa `SceneTarget` (échantillons de la
fenêtre) quand il y a du brouillard, sinon sur la fenêtre ; ciel, puis `EngineSkybox` et `EngineRender` appelés un à un avec la
pile de la façade, obstacles, passe monde du combat ; brouillard, surcouche, voile. **Sans ombre** : `InsetShadows.suspend` éteint
les corps célestes et refait le choix des lanceurs (`InsetShadows:40-58`), les récepteurs voient zéro lanceur.

**Labos** : le labo d'armes est un `Lab` du kit d'ege (`WeaponLab`, sur l'API depuis R4.3g) : rien à faire ici. Le labo de carte
(`lab/LabView`, `--lab`) est un petit rendu du jeu : cartes (`:378`), `ViewPass.open` (`:386`), ciel, `env.render`,
`LitMeshRenderer`, `LabPainter`.

### 1.8 Ce que dementia appelle dans ege et eMapRender, et ce qui change

| Appel d'aujourd'hui | Où | Devient | Sous-lot |
|---|---|---|---|
| `env.renderShadowMaps("default")`, `env.render(20, "default")` | `GameSceneWidget:485`, `:510` ; `LabView:378`, `:395` | `env.renderAhead(vue)`, `env.render(delta, vue, passe)`, `env.renderAfter(delta, vue, passe)` (R4.3h) | R4.5a |
| `engine.render(delta, caméra)` sur `EngineSkybox` et `EngineRender`, pile posée à la main | `InsetRenderer:449` | `env.render(delta, vue, passe, RenderOptions)` : engines nommés, sans ombre (§2.1) | R4.4a, R4.5a |
| `InsetShadows.suspend` / `resume` | `InsetShadows:40-58` | set 0 de la vignette écrit avec `Shadows.none()` (cartes factices, zéro lanceur : la même arithmétique) | R4.5a |
| `ShadowCaster.renderShadowDepth()` | `TreeShadowCaster`, `ObstacleShadowCaster` | `drawsThroughRenderApi()` + `renderShadowDepth(ShadowDepthDraw)` | R4.5b |
| `ShadowRender`, `EngineShadow.getShadowTextureId` / `getLightSpaceMatrix` | `LitMeshRenderer:101`, `:213`, `ObstacleRenderer:79`, `:168`, `:316-323` | set 0 de la vue (`SceneDraw.set0()`, `ViewSet0.bind`) | R4.5c |
| `ShaderAssembler.program` | `LitMeshRenderer:192`, `ObstacleRenderer:141`, `SkyScene:78` | programmes natifs chargés par le périphérique | R4.5c |
| `ComponentRenderMeshPalette(vert, frag)` + bloc posé sur le programme partagé | `LampEntities:112`, `SkyScene:48`, `:156` | constructeur à quatre `Uri` (natif) + `setDrawExtras` | R4.4a, R4.5c |
| `MapSceneBuilder.stepped(…).terrainShaders(vert, frag)` + `ShadingUniforms` sur le programme partagé | `GameScene:168-173`, `MainMenuWindow:552-588`, `LabScene:77-82`, `SkyScene:44-49`, `:80` | shaders natifs + `MapScene.setTerrainExtras(DrawExtras)` | R4.4b, R4.5c |
| `ComponentRenderTerrain.getLights`, `TerrainLights.setAmbient`, `MapScene.getGroundChunkEntities` | `SkyScene:148-150`, `:208-209`, `GameScene:279` | inchangés | — |
| `ResourceColored3DObject` | `CombatRenderer:381`, `:468`, `:2258` ; `InsetRenderer:133`, `:161`, `:485` ; `UnderwaterView:39`, `:98` ; `LabPainter:24`, `:41` | `ShapeRenderer` d'ege, fondu `CONSTANT_ALPHA` (R4.4a) | R4.5d, R4.5e |
| `ViewPass.clearFacadeView`, pile de matrices, `blendFuncAuto` pour ewol | `GameSceneWidget`, `InsetRenderer`, `LabView` | derrière `SceneView.facadeUsable()`, jusqu'à R4.2 | R4.5a, R4.5e |

### 1.9 Ce que les six images voient

| Scène | Ce qu'elle couvre |
|---|---|
| `village_day` | terrain (shaders de dementia), obstacles et bâtiments, arbres (éclairés, imposteurs), lampes, ciel, trois cascades, HUD |
| `night_fog`, `night_fog_msaa` | les mêmes de nuit, lampes allumées, brouillard ; la cible à 1 puis 4 échantillons et sa résolution |
| `range` | vignettes (deux vues, brouillard par vignette, sans ombre), tirs, éclair de bouche, arme |
| `range_impacts` | bulle, boule de feu et éclair d'une roquette : les fondus `CONSTANT_ALPHA` |
| `menu` | l'interface d'ewol |

Elles ne voient pas : le voile sous l'eau, la lunette (`ZoomView`, `ScopeOverlay`, projection de l'arme), le labo de carte, le
terrain lanceur (coupé). Les décalques ne se voient que si un tir touche une surface : à vérifier sur l'image de différence de
R4.5c. D'où Q-R4-10 et les captures du labo (§6).

## 2. eMapRender sur l'API (R4.4)

### 2.1 Ce qu'ege ajoute d'abord (R4.4a)

Quatre ajouts, tous pour les appelants qui donnent leurs programmes ou leurs vues à ege ; rien n'en change pour ege lui-même.

```java
/** Values a caller writes into the Draw block of the programs it gives to ege; names resolved once per program. */
public interface DrawExtras {
	/** The uniforms this caller writes: a program whose other uniforms ege writes is accepted. */
	Set<String> names();
	/** Changes whenever a value changes: the block is copied again only then. */
	long version();
	/** Write the values by name; a name the program does not declare is skipped (UniformRef ABSENT). */
	void write(DrawWriter writer);
}
```

- **`DrawExtras`** : `MeshDrawer.Request.extras(DrawExtras…)` ; `MeshDrawer.refusal()` n'écarte plus un programme dont chaque uniform
  inconnu d'ege est dans `names()` ; l'écrivain résout chaque nom une fois, comme `DrawBinder` (un membre absent est ignoré). Sous GL,
  un programme hérité a déjà tous ses uniforms libres dans `Draw` (`RENDER_R4.md` §3.3) : le même code sert les deux dialectes.
  `ComponentRender.setDrawExtras` pour les composants d'ege (les lampes de dementia). **Pourquoi le `Draw` et pas le set 0** (la
  question que `RENDER_R4.md` §3.3 laissait à R4.5) : `gale:view_scene.glsl` reste générique, sans état propre au jeu ; une partie de
  ces valeurs change par dessin (`in_body`, `in_heldLight`) et doit être au `Draw` de toute façon ; le coût est une copie d'environ
  0,5 Ko de plus par dessin (bloc « Surface light » et 8 lumières dynamiques), réutilisée tant que `version()` ne change pas, pour
  quelques centaines de dessins par frame : moins de 1 Mo dans l'anneau. Un set 3 « valeurs de l'application par vue » serait un
  changement de la convention de gale (trois sets) : seulement si la mesure de R4.5c le demande.
- **`Light.range`** : `ege:lights.glsl` gagne `float range` après `radius` (décalage 72 : la structure std140 reste à 80 o, les
  programmes d'ege ne le lisent pas) ; `LightBlock` l'écrit depuis la portée de la lumière, `Request.lights` le porte. Le terrain
  (eMapRender et dementia) lit `range` (sa portée : « plus de lumière au-delà ») ; `lampPalette` lit `radius` (la taille de la
  source, le sens d'ege). Deux sens, deux membres : aucun shader ne change de calcul. **0 veut dire illimité** : la règle d'un shader
  qui lit `range` est `if (range <= 0.0 || distance < range)` (puis un fondu vers `range`) ; une lumière sans portée, un soleil et un
  emplacement vide valent 0 et n'éteignent rien. Elle est écrite dans `ege:lights.glsl`. `EngineLight` donne à une lampe locale la
  portée que la lampe porte (`Light.getRange()` au-dessus de 0), sinon celle de `setLightRange(lampe, …)`, sinon celle du moteur
  (50 m) : c'est la distance avec laquelle elle est choisie et celle que le shader lit.
- **`ShapeRenderer`** : le fondu `CONSTANT_ALPHA` (clé du pipeline, `setBlendConstant(0, 0, 0, a)` par groupe) et le test sans
  écriture, pour les lueurs du combat, le voile, les repères et le labo de carte ; les facteurs d'alpha égaux à ceux de
  `glBlendFunc(CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA)`, qui s'applique aussi à l'alpha (les images comparent les quatre canaux).
  Les écarts de sémantique avec `ResourceColored3DObject` (`RENDER_R4.md` §3.6, points 1 à 3) sont revus à chaque appel de dementia.
- **Vues sans ombre et engines choisis** : `Environement.render(delta, SceneView, ViewPass, RenderOptions)` avec
  `RenderOptions.engines(nom…)` (aujourd'hui `EngineSkybox`, `EngineRender`) et `RenderOptions.withoutShadows()` (le set 0 écrit avec
  `Shadows.none()`). Une telle vue n'a pas de `renderAhead` : elle n'entre pas dans la paire de `ScenePasses` (8.2, correction 6).
  L'étape de vue du moteur d'ombres ne tourne pas non plus (`wants("shadow")` faux, même si les engines nommés l'incluent) : les cartes
  de la vue principale et son `renderAhead` ne sont jamais refaites ni consommées par une incruste. Un repli de la façade y écrit
  `in_shadowCasterCount = 0`.

### 2.2 Le terrain (R4.4b)

- **Maillage** : `ComponentTerrainGeometry` donne une `MeshDraw` faite à chaque dessin depuis `ResourceVirtualArrayObject.drawInfo()`
  (flux 0 position, 2 normale, 3 couleur `vec4` ; sans index ; `TRIANGLES` ; sans couche), jamais gardée (8.1, « Pour R4.3c »).
- **Dessinateur** : `ComponentRenderTerrain` passe par `apiDrawer(context)` comme les composants d'ege (8.4) : un `MeshDrawer` par
  couple de shaders dans le `SceneDraw` d'`EngineRender`.
- **Lumières** : `TerrainLights.select(bornes)` (≤ 8 par tronçon) en `Request.lights`, avec `range` ; soleils (`in_sunCount`,
  `in_lightCount`) et ambiance (`in_ambient`) par un `DrawExtras` interne à eMapRender ; les valeurs de l'appelant par
  `MapScene.setTerrainExtras(DrawExtras)`, données à chaque tronçon.
- **Ombres** : un programme natif lit le set 0 (`gale:view_scene.glsl`, `ege:shadow/csm_view.glsl`) ; un programme hérité sous GL a
  ses cartes au set 1 et ses matrices au `Draw` (les deux dialectes de `RENDER_R4.md` §3.3) : plus de `getShadowTextureId`, de
  `ShadowRender` ni de `GlInterop.glName`.
- **État** : celui que la façade applique aujourd'hui, mesuré par la sonde de R4.3c (mélange, culling, profondeur) dans dementia et
  dans les éditeurs. Le terrain de dementia est dessiné après `handToFacade()` dans l'état laissé par ewol (`GameSceneWidget:548-549`
  rallume le mélange à chaque frame) : `ALPHA` avec un alpha de 1 donne les mêmes couleurs et le même alpha qu'`OPAQUE`, mais seule la
  sonde dit si `terrain.frag` sort partout un alpha de 1 (8.4 : seule la sonde avait vu l'écart du mélange).
- **Repli** (règle de R4.3c) : un programme que l'API refuse (le terrain de dementia tant qu'il ne déclare pas son bloc, R4.5c), ou qui
  ne charge pas, est dessiné par la façade sous GL (une ligne `INFO`), rien sous Vulkan (un `WARN`).
- **Shaders** : `terrainNative.vert/.frag` (portage mécanique de `terrain.*`, `range` gardé, l'include sans préfixe remplacé par le set
  0 et `csm_view`) devient le défaut de `MapSceneBuilder` ; l'hérité `terrain.*` est supprimé (aucun utilisateur à l'exécution ;
  `TerrainShaderAssemblyTest` suit), et la `csm.glsl` héritée d'ege perd un includer. `basicTexturedNative.*` à côté de
  `basicTextured.*`. Le `pom` d'eMapRender gagne `shader-check` et `shader-build` (`glslc`, `spirv-cross`) ; `-Dexec.skip=true` :
  pas de sorties natives, le terrain par défaut ne se dessine pas (un avertissement ; personne ne s'en sert).

### 2.3 Maillages texturés, lanceur, ce qui reste

- **`ComponentRenderMeshTextured`** par le `MeshDrawer`, comme les composants texturés d'ege : set 1 (`MaterialSets`, la texture du
  terrain, son `samplerDesc()`), lumières par `LightBlock` (ce que faisait `LightRender`), set 0 pour les ombres ; repli de la façade
  sous GL.
- **Lanceur** : `ComponentTerrainGeometry` répond `drawsThroughRenderApi()` et donne ses flux (`drawInfo()`, positions seules, sans
  index) à `ShadowDepthDraw.draw` ; son `renderShadowDepth()` de la façade reste vide. Coupé par défaut ; dementia ne l'allume pas.
- **`WaterPlane`** reste à la façade : il n'est dessiné que dans l'`onDrawScene` des éditeurs, avec leurs outils (R4.6, par
  `ShapeRenderer`).
- **Cliquet** : troisième compteur (imports de `gale.backend3d`, uniforms par nom, `ResourceColored3DObject`), valeurs mesurées.
  `OpenGL.` ≈ 5 → ≈ 5 : les replis de la façade restent, comme dans ege, et partent avec elle.

### 2.4 Les éditeurs

R4.4 ne commet rien dans les éditeurs. Ils changent pourtant à l'exécution : le mode texturé d'eMapFactory passe par l'API. Vérifiés
comme en R4.3h (Xvfb à soi, `-Dgale.debug=true`, `MESA_DEBUG=1`, harnais `ScriptedEditor` hors dépôt) : mode texturé, couleur unie,
fil de fer, plan d'eau, un objet posé et sélectionné ; 0 px ou un écart expliqué (les outils de `onDrawScene`, par la façade en
[-1, 1], posés sur un terrain dessiné en [0, 1]), aucune erreur GL.

## 3. dementia sur l'API (R4.5)

### 3.1 La frame cible

```
// GameSceneWidget.onDraw ; sous GL, les appels qui rendent à ewol son état restent, derrière facadeUsable(), jusqu'à R4.2
main = new SceneView("default", camera, projection /* [-1, 1] */, rect /* pixels du framebuffer */)
prepare(frame)                       // hors de toute passe : ciel, brouillard, LOD, formes du combat, tampons et atlas
env.renderAhead(main)                // AHEAD : cartes d'ombre, tous les lanceurs par l'API ; render.prepare, skybox.prepare
view = fogged ? sceneTarget.openPass(horizon) : ViewPass.open(rect, horizon)
try (view) {
	sky.draw(view, …)                // BACKGROUND (déjà sur l'API)
	env.render(delta, main, view)    // OPAQUE : terrain (eMapRender), lampes (ege)
	obstacles.render(view, main)     // OPAQUE : arbres, imposteurs, obstacles, détails
	combat.renderWorld(view, main)   // OPAQUE : corps, décors, objets, décalques ; TRANSPARENT : lueurs du monde
	env.renderAfter(delta, main, view)
	if (!fogged) over(view, main)    // traits, arme (sa vue, profondeur effacée), ampoules, voile
}                                    // fermeture : résolution MSAA (couleur, profondeur ANY) si hors écran
if (fogged) {
	try (post = fogRenderer.composite(sceneTarget, main, rect)) {   // passe sur la fenêtre, au rectangle de la vue
		over(post, main)
	}
}
// HUD (ewol) ; puis chaque vignette : sa SceneView, sa SceneTarget, son brouillard, son over ; puis leur HUD (ewol)
```

- **Rien n'est envoyé dans une passe** (règle d'envoi, `RENDER_API.md` §2.2) : aujourd'hui `beginFrame` tourne dans la passe de la vue
  (`GameSceneWidget:518`) et `LitMeshRenderer` envoie ses tableaux au dessin (`:104`, `:343`). Les formes refaites à chaque frame vont
  dans l'anneau de la frame (`ViewPass.transientVertices`, valable toute la frame : partagées par la vue principale et les
  vignettes, comme aujourd'hui) ; la géométrie qui dure (arbres, obstacles, imposteurs, atlas) dans des `GpuBuffer` et `GpuTexture`
  faits ou refaits dans `prepare`, les anciens par `destroyLater`.
- **Tous les dessinateurs prennent la `SceneView`** : projection, caméra, frustum (`TreeRenderer:471` lit aujourd'hui la pile).
- **L'ordre ne change pas** (`RENDER_R4.md` §3.4) : ciel, `env.render` (terrain, lampes), arbres, obstacles, passe monde du combat.
- **Le brouillard reste une passe de dementia** (Q-R4-7) : `SceneTarget` et `FogRenderer` sont sur l'API depuis le pilote 3 ;
  `composite` ouvre sa passe sur la fenêtre au rectangle de la vue et `over` s'y enregistre après le quad, testé contre la profondeur
  que le brouillard écrit (`gl_FragDepth`). Ce qui se dessinait par la façade hors de toute passe (`renderOverlay`, le voile) entre
  dans une passe : sous Vulkan rien ne se dessine hors passe. Sans brouillard, `over` est la fin de la passe de la vue, sur la même
  profondeur qu'aujourd'hui.
- **L'arme** a sa projection (`viewModelProjection`, la lunette : `CombatRenderer:833-841`) : une `SceneView` à elle (même caméra,
  projection de l'arme), son set 0 écrit avec les ombres de la vue principale (la recherche d'ombre part de la position du monde, pas
  de la projection), lié après `clearDepth(rect, 1)` dans la passe (aujourd'hui `CombatRenderer:2311`).

### 3.2 Les vignettes

- Chaque vignette est une `SceneView` (`inset.side`, `inset.top` : caméra et projection de `InsetCamera.View`, rectangle de la
  vignette) sans `renderAhead` ; `env.render(delta, vignette, passe, RenderOptions.engines(EngineSkybox, EngineRender).withoutShadows())`
  remplace l'appel des engines un à un et `InsetShadows` : les récepteurs voient zéro lanceur comme aujourd'hui, et les cascades de
  la vue principale ne sont plus rechoisies au milieu de la frame.
- Une `SceneTarget` par vignette (échantillons de la fenêtre), son brouillard et son `over` (repères par `ShapeRenderer`
  `CONSTANT_ALPHA` sans profondeur, voile) comme la vue principale.
- La sauvegarde de l'état autour des vignettes (viewport, scissor, pile : `InsetRenderer:208-263`) ne sert plus qu'à ewol : derrière
  `facadeUsable()` jusqu'à R4.2.

### 3.3 Arbres, obstacles, maillages éclairés, décalques

- **Un programme `surfaceNative`** pour `LitMeshRenderer` (formes du combat, corps, décors, objets, décalques, arme),
  `ObstacleRenderer` (obstacles, détails, braises) et la passe éclairée des arbres : set 0 de la vue (`SceneDraw.set0()`), bloc
  « Surface light » et valeurs par dessin au `Draw` par l'écrivain de `ShadingUniforms` devenu un `DrawExtras`, transformée en push
  constant. Les dessinateurs de dementia font leurs pipelines et leurs blocs eux-mêmes, sur le modèle de `SkyRenderer` et
  `FogRenderer` (objets faits au premier dessin, refaits sur un autre périphérique, rendus par `destroyLater`).
- **Pipelines** : `OPAQUE` (chaque dessinateur coupe le mélange aujourd'hui), culling mesuré par la sonde, `LESS_WRITE` ; décalques :
  le même plus `DepthBias(-2, -1, 0)` (`polygonOffset(-1, -2)` : constante −2, pente −1).
- **Imposteurs** : `impostorNative` (`discard` → `terminateInvocation`), l'atlas en `GpuTexture` avec l'échantillonneur de la
  texture d'aujourd'hui (`samplerDesc()` ; ses mips, si GL les fait, par `MipTexture` d'ege : à vérifier), les quads dans un
  `GpuBuffer` refait quand les niveaux de détail changent.
- **Terrain** : les shaders natifs de dementia donnés à eMapRender (`terrainShaders`) et le même `DrawExtras` par
  `MapScene.setTerrainExtras` : plus de `ProgramShading` sur un programme partagé.

### 3.4 Les lampes et `lampPalette`

- Dessinées par `ComponentRenderMeshPalette` d'ege, constructeur à quatre `Uri` (natif), `setDrawExtras(ombrage)` : le bloc
  « Surface light », `in_body`, `in_heldLight`, `in_dynamicCount` et `in_dynamic[]` (tableau de structures std140 au `Draw`),
  `in_surfaceSet` écrit à 1. Le refus « uniforms inconnus » (8.4) tombe.
- **L'include sans préfixe** (`shadow/csm.glsl`, résolu aujourd'hui dans la bibliothèque d'ege par `ShaderAssembler`) devient
  `gale:view_scene.glsl` + `ege:shadow/csm_view.glsl` ; `in_shadowMap[12]` est indexé dynamiquement (`shaderSampledImageArrayDynamicIndexing`,
  exigé par le backend Vulkan ; le commentaire `lampPalette.frag:20` parle de la règle de GLSL 4.00).
- **Les varyings en tableaux** (`io_toLightVector[8]`, `io_fragPosLightSpace[12]`), que `ShaderBuild` refuse entre étages, sont
  aplatis en varyings nommés comme pour les shaders natifs de `scene-check` (8.4, écart 7) : l'arithmétique ne change pas. Il y en
  avait alors 26 emplacements (104 composantes à 4 par emplacement, comme Vulkan les compte), au-dessus des 16 emplacements que Vulkan
  garantit (`maxVertexOutputComponents` = 64) ; lavapipe, les GPU de bureau et le Steam Deck en ont 128. **Gale ne vérifie rien** (ni à
  la création du pipeline ni ailleurs : seul `GpuInfo` lit la limite) : un GPU qui n'en aurait que 64 refuserait le programme à sa
  façon, sans message de gale. Revue de R4.5c : les 12 positions en espace lumière sont calculées dans l'étage de fragment depuis
  `io_worldPosition`, comme `terrain` et `surface`, et les deux sorties que le fragment ne lisait pas (`io_toCameraVector`,
  `io_fowVisibility`) sont supprimées : **12 emplacements, 48 composantes**, sous les 64 garanties ; les six scènes restent à 0 px (compte exact,
  `REF_FUZZ=0` : le produit par pixel de `in_lightSpaceMatrix[i] * vec4(io_worldPosition, 1)` ne déplace aucun pixel de ces scènes, il n'est
  pas prouvé identique au bit près à l'interpolation du produit par sommet). Le garde
  est `ShaderResourcesTest` (emplacements × 4 contre 64, `gl_Position` hors du compte), pas gale.
- `DrawBinder` cherche aussi `in_material`, absent de `lampPalette` : ignoré.

### 3.5 Translucides et ce qui passe sur l'image

- **Lueurs** (`drawGlow`) : `ShapeRenderer` en `CONSTANT_ALPHA`, `setBlendConstant` par groupe dans l'ordre de `visibleGroups`, test
  sans écriture (sans test pour les éclairs à la première personne) ; à l'étape `TRANSPARENT` pour celles du monde, dans `over` pour
  celles de l'arme.
- **Voile sous l'eau** : un quad sur le rectangle de la vue, `CONSTANT_ALPHA`, sans profondeur, même couleur, opacité **de la rampe de `alpha()`** jusqu'au plafond de 0,45
  (décision de l'utilisateur, 2026-12-07 : voir la revue de R4.5d, §9 ; elle était fixe à 0,3 jusque-là).
- **Repères des vignettes** (`CONSTANT_ALPHA`, sans profondeur), **surcouche du labo de carte** (`CONSTANT_ALPHA`, test).
- **Le fondu par le brouillard** se calcule sur le CPU (`FogField` du tick, `FogMemo`) : inchangé.

### 3.6 Ce qui reste à la façade

- **Jusqu'à R4.2** : le HUD, le HUD des vignettes, le menu (ewol) ; dans `GameSceneWidget`, `InsetRenderer` et `LabView`, les appels
  qui rendent à ewol son état : sa caméra 2D (`getCameraMatrix`, `push`, `pop`, `setCameraMatrix`), le test de profondeur coupé et
  la profondeur effacée avant le HUD, le mélange rallumé après, le viewport lu (`GameSceneWidget:648`), le viewport et
  `clearFacadeView` d'une vue sur la fenêtre sous GL (la passe les lit, R4.3h). Tous derrière `SceneView.facadeUsable()`, sautés là
  où la façade ne tourne pas. Estimation : **≈ 25 `OpenGL.`** à la fin de R4.5 (`GameSceneWidget` ≈ 10, `InsetRenderer` ≈ 10,
  `LabView` ≈ 6), `GlInterop.` 0, le compteur caché réduit aux imports de `OpenGL` et `Flag` de ces trois fichiers (plus `PixelRect` et `FrameCapture`, qui
  vivent dans `backend3d` sans être la façade).
- **Jusqu'à S1** : rien du dessin. Sous GL le jeu garde sa fenêtre AWT ; S1 donne ses entrées à la fenêtre SDL3.
- **Fin de R4 pour ces modules** : les replis de la façade d'eMapRender et ces ≈ 25 appels partent avec la façade. Les appelants de
  `TransformRender`, `ShadowRender`, `getShadowTextureId`, `GlInterop.glName`, `ShaderAssembler` et des lanceurs de la façade ont
  disparu : ege peut les supprimer, avec la `csm.glsl` héritée une fois R4.3i fait (les « zéros d'ege » de `RENDER_R4.md` §4).

### 3.7 La profondeur [0, 1] dans le jeu

- **Toujours un seul point de conversion** : le CPU reste en [-1, 1] (projection de la `SceneView`, frustum, cascades, inverses du
  brouillard dans `FogUniforms`) ; le set 0 est écrit en [0, 1] par ege. Les blocs de dementia qui portent une projection la
  convertissent par `ClipSpace.zeroToOne` ; le ciel n'en a pas besoin (profondeur coupée).
- **Le brouillard** lit la profondeur résolue, une profondeur fenêtre, et reconstruit par `depth * 2 - 1` avec l'inverse de la
  projection [-1, 1] : juste dans les deux conventions (`RENDER_R4.md` §3.7), inchangé.
- **Ce qui changera des pixels** : la profondeur fenêtre de l'API égale celle de la façade à quelques unités des 24 bits près (8.7 ;
  8.9 a mesuré −4 à +2 hors du sol coupé par le plan proche). Classes attendues : (1) contacts avec le sol (pieds, obstacles et arbres
  plantés dans le terrain) ; (2) faces confondues des modèles ; (3) **décalques** : leur biais (−2 unités, −1 de pente) est de l'ordre
  de cet arrondi, un décalque dans une convention posé sur un terrain dans l'autre peut perdre des pixels ; d'où terrain et
  décalques dans le même sous-lot (R4.5c) ; (4) brouillard : une distance reconstruite depuis une profondeur à quelques unités près ;
  l'effet sur la transmittance est attendu bien sous un niveau, à mesurer (ablation : brouillard nourri de l'ancienne profondeur).
  Pas de grand quad coupé par le plan proche dans le jeu (le terrain est en tronçons) : à confirmer par les comptes aux contacts.

## 4. Sous Vulkan

### 4.1 La première configuration de dementia

| Configuration | Sous Vulkan | Ce qu'il faut |
|---|---|---|
| **banc 3D sans ewol** (`dementia/tools/scene-bench.sh`, `record` et `compare`, `--backend vulkan`, Q-R4-8) : `village_day`, `night_fog`, `night_fog_msaa`, `range`, `range_impacts` dessinées par la frame du jeu dans la fenêtre de la frame, sans HUD ni menu ; sous GL (Xvfb, llvmpipe) puis sous Vulkan (`-Dgale.window=headless`, lavapipe seul), comparées région par région comme `scene-check` (8.10) | **la première : R4.5f, à la fin de R4.5** | R4.4a, R4.4b, R4.5a à R4.5e (toute la 3D sur l'API, shaders natifs, la frame sortie du widget) ; gale et ege tels quels (R4.3h fait) ; **ni R4.2 ni S1** |
| `reference-images.sh compare --backend vulkan` : les 6 scènes, `-Dgale.backend=vulkan -Dgale.window=headless`, fenêtre à 1 échantillon (`-Dgale.vk.windowSamples=1`, comme les références sous Xvfb), comparées aux références GL avec une tolérance par scène | après R4.2 : la moitié « images » de R6.10 | R4.2 (§4.2) ; `--capture` ne prend aucune entrée : pas besoin de S1 |
| partie complète (`smoke.sh`, `play.sh`) dans la fenêtre SDL3 | après S1 : R6.10 entier, porte de R6bis | S1 (§4.3) |
| éditeurs | non, par décision (AWT + GL, R6bis) | — |

Le banc prend la frame à la `SceneView`, il ne passe ni par un widget ni par la façade : la classe qui dessine la 3D d'une frame
(sortie de `GameSceneWidget.onDraw`, appelée par le widget et par le banc) est la même. La MSAA de `night_fog_msaa` demande
`DepthResolve.ANY`, que le backend Vulkan donne en `SAMPLE_ZERO` (lavapipe l'a, R6). Tolérances attendues (mesurées en R4.5f,
écrites dans le script, chaque nombre justifié) : bords MSAA llvmpipe contre lavapipe, lignes d'un pixel (s'il y en a dans la 3D du jeu :
les repères des vignettes), filtrage des textures à la limite d'un texel (8.10 : environ 300 pixels à 1 niveau), mips de
l'atlas (R6.6), orientation des cibles hors écran sous Vulkan (non retournées, `RENDER_API.md` §7 : les coordonnées du quad du
brouillard restent justes).

### 4.2 Ce qu'il faut de R4.2 (ewol), exactement

1. **Des passes de fenêtre** : ewol dessine ses widgets dans des passes sur la fenêtre de la frame (effacée à la première, `LOAD`
   ensuite) et appelle un widget qui ouvre ses propres passes (`GameSceneWidget`, `Ege3DSceneWidget`, les `LabView`) **hors** de
   toute passe d'ewol, ou lui donne la sienne ; dementia doit pouvoir enchaîner ses passes (ombres, cible de la scène, brouillard),
   le HUD par-dessus, les passes des vignettes, puis leur HUD (`GameSceneWidget:545-550`, `:595`).
2. **Le rectangle du widget en pixels du framebuffer** (pas en pixels logiques du lot de mise en page) et la projection 2D donnée par
   ewol : la fin de `getCameraMatrix` / `push` / `pop` et du viewport lu (`GameSceneWidget:648`).
3. **`CompositingGC`, `CompositingText`, `CompositingImage` sur l'API** (HUD, `ScopeOverlay`, HUD des vignettes, menu), capables de
   dessiner dans une passe que le widget a ouverte ou qu'ewol ouvre en `LOAD` sur la fenêtre ; sans profondeur.
4. **Plus de `GlInterop.currentTarget` ni de `ViewPass.clearFacadeView`** : `ViewPass.open(rect)` sans façade va dans la fenêtre de
   la frame (existe depuis R4.3h).
5. Plus d'état rendu par le widget (mélange, `blendFuncAuto` après le HUD) : chaque dessin d'ewol porte le sien.
6. Un cliquet de la façade pour ewol (aucun aujourd'hui, environ 104 usages), qui finit à 0.

### 4.3 Ce qu'il faut de S1

1. Les entrées de la fenêtre SDL3 traduites en `WindowListener` (clavier, boutons, molette, mouvement relatif et capture du pointeur
   pour la visée, saisie de texte des menus), plein écran, écrans, focus (`RENDER_VULKAN.md` §9.1, R6.7, « Pour S1 »).
2. **De quoi piloter `smoke.sh`** : il lance le jeu sous Xvfb et le pilote par `xdotool` et `import`. SDL3 fait la surface lui-même :
   son pilote vidéo x11 sur Xvfb avec lavapipe garderait `xdotool` (à essayer en S1) ; sinon des entrées injectées sans X (pilote
   `offscreen`, `--debug-api` ou un script d'entrées). Les images de référence n'en ont pas besoin.
3. L'essai sur un vrai GPU (`VkWindowDemo`, puis le jeu), par l'utilisateur.

## 5. Sous-lots

Chaque sous-lot fait un ou deux commits par dépôt, garde tous les builds verts, et laisse les **6 scènes de dementia à 0 px**
(`REF_FUZZ=0 REF_MAX_PIXELS=0`) **sauf accord de l'utilisateur** : un écart est mesuré, rangé par classe, montré, jamais réenregistré
sans lui (Q-R4-6). Les éditeurs sont vérifiés à l'exécution quand eMapRender ou ege change ce qu'ils dessinent. « Sonde » = les
restitutions par frame et l'état appliqué (`GlStateCache`, non commise), données dans les faits.

| Lot | Dépôts, commits | Contenu | Prouvé par | En parallèle | Cliquets (estimés) |
|---|---|---|---|---|---|
| **R4.4a** ce qu'ege doit aux appelants | ege 1–2 | `DrawExtras` (`MeshDrawer`, `ComponentRender.setDrawExtras`), `Light.range`, `ShapeRenderer` en `CONSTANT_ALPHA` et test sans écriture, `RenderOptions` (engines nommés, vue sans ombre) | périphérique nul : programme accepté ou refusé selon `names()`, blocs aux décalages de la réflexion, `version()` réutilisée, nom absent ignoré, `range` à 72 dans une structure de 80 o, pipelines et constante par groupe, facteurs d'alpha, vue sans ombre (cartes factices, zéro lanceur) ; `scene-check` 4 scènes à 0 px (hérité et natif) et sous Vulkan dans ses tolérances ; dementia 6 × 0 px ; éditeurs : compilés (aucun appel) | R4.2, S1 | ege 61 / 2 inchangé |
| **R4.4b** eMapRender sur l'API | eMapRender 2 (code et shaders ; cliquet et `CLAUDE.md`) | §2.2 et §2.3 : terrain et texturés par le `MeshDrawer`, `terrainNative` par défaut et `basicTexturedNative`, `terrain.*` hérité supprimé, lanceur de l'API, `pom` des shaders, `MapScene.setTerrainExtras`, troisième compteur | tests sur le périphérique nul (un dessin par tronçon, `MeshDraw` sans index, lumières et `range`, set 0 natif contre set 1 hérité, extras, repli d'un programme qui déclare un uniform inconnu, lanceur dans chaque cascade) ; dementia 6 × 0 px (son terrain refusé, dessiné par la façade, la ligne `INFO` au journal) ; éditeurs à l'exécution (§2.4) ; sonde | R4.5a, R4.5b (autre dépôt) | eMapRender ≈ 5 / 0 (replis), caché mesuré |
| **R4.5a** la frame par `SceneView` | dementia 1–2 | `SceneView` de la vue, des vignettes et de l'arme ; `renderAhead` / `render` / `renderAfter` ; vignettes par `RenderOptions`, `InsetShadows` supprimé ; `prepare` hors passe (anneau pour les formes) ; `over` dans la passe du brouillard ou en fin de vue ; dessinateurs encore à la façade, nourris par le pont GL ; troisième compteur dans le cliquet de dementia (imports de `gale.backend3d`, uniforms par nom, `ResourceColored3DObject`, comme loader3d, ege et eMapRender), valeur mesurée | 6 × 0 px ; `village_day` et `night_fog` sous `-Dgale.debug=true` + `MESA_DEBUG=1` ; sonde (restitutions inchangées : `village_day` 4, `night_fog` 5, `range` 9) ; tests de dementia (vignette sans ombre) | R4.4b | 157 → ≈ 150 ; caché mesuré (≈ 90 : 36 imports, ≈ 49 appels, 4 fichiers à `ResourceColored3DObject`) |
| **R4.5b** lanceurs d'ombre | dementia 1 | `TreeShadowCaster`, `ObstacleShadowCaster` sur l'API (leurs sommets dans des `GpuBuffer` faits dans `prepare`, ou `drawInfo()`) | cartes relues texel par texel, avant / après (méthode de 8.3 : lumière orthographique, conversion après le produit, identiques au bit hors des sommets nés d'un découpage) ; 6 × 0 px attendus ; sonde : plus d'état de la façade dans les passes d'ombre | R4.4b | `OpenGL.` inchangé ; caché ≈ −4 |
| **R4.5c** la scène opaque | dementia 2 (shaders et écrivain ; dessinateurs), eMapRender 0–1 | §3.3 et §3.4 : `surface`, `terrain`, `lampPalette`, `impostor` natifs ; `LitMeshRenderer`, `ObstacleRenderer`, `TreeRenderer` ; terrain par eMapRender et lampes par ege avec le `DrawExtras` de l'ombrage ; décalques en `DepthBias` ; `ShaderAssembler`, `ShadowRender`, `GlPrograms` et les shaders hérités partis (Q-R4-9) | comptes exacts par scène ; **ablation par dessinateur** dans le scratch (un seul passé à l'API à la fois) pour ranger chaque pixel dans une classe de §3.7 ; sonde d'état par dessinateur contre la façade ; `ShaderResourcesTest`, `NightReadabilityTest` ; tests sur le périphérique nul ; temps d'enregistrement de la vue avant / après (`village_day`, `range`) ; Q-R4-6 | — (visible : en série) | ≈ 150 → ≈ 113 |
| **R4.5d** translucides et `over` | dementia 1 | lueurs, éclairs à la première personne, arme et lunette (`SceneView` de l'arme, `clearDepth`), voile, par `ShapeRenderer` et `surfaceNative` | `range`, `range_impacts` comptes exacts ; scènes de Q-R4-10 ; sonde d'état (facteurs de mélange, constante) | — (en série) | ≈ 113 → ≈ 82 |
| **R4.5e** vignettes et labo de carte | dementia 1 | le reste d'`InsetRenderer` (rectangles des passes, repères), `LabView` et `LabPainter` du labo de carte ; le rendu à ewol derrière `facadeUsable()` | `range` ; labo de carte par `smoke.sh` (`--lab`, captures `building` et `roofless`) avant / après, compte exact ; labo d'armes : 6 captures inchangées | — (en série) | ≈ 82 → **≈ 25** / 0 |
| **R4.5f** banc 3D et Vulkan | dementia 1–2, gale doc | la frame 3D sortie du widget ; `SceneBenchApplication` (sources de test) ; `tools/scene-bench.sh` (`record`, `compare`, `--backend vulkan`) ; tolérances par région | GL : 5 scènes, deux dessins égaux ; Vulkan : dans les tolérances, 0 message de validation (synchronisation comprise, avec et sans debug), deux tirages égaux ; 6 × 0 px (le jeu inchangé) | la partie GL dès R4.5a | — |

```
R4.4a (ege) ──┬── R4.4b (eMapRender) ─────────┐
              └── R4.5a ── R4.5b ──────────────┴── R4.5c ── R4.5d ── R4.5e ── R4.5f
ewol R4.2, S1 : en parallèle de tout ; images sous Vulkan (R6.10) après R4.2 et R4.5e ; partie complète après S1
```

- **En série** : R4.5b à R4.5e se voient dans les images ; un écart doit être attribué à un seul sous-lot, mesuré contre la même base.
  R4.5a et R4.5b peuvent s'échanger (0 px attendus tous deux).
- **R4.5c est un seul sous-lot** pour que terrain, obstacles, arbres, corps et décalques changent de convention ensemble : par
  dessinateur, chaque étape créerait des contacts entre une surface en [0, 1] et une en [-1, 1], des écarts transitoires à expliquer
  puis à réexpliquer. L'attribution se fait par ablation dans le scratch, pas par des commits intermédiaires.
- **Coordination avec la session ewol**, qui commet dans dementia, les éditeurs et ege, et installe dans `~/.m2` :
  - chaque sous-lot travaille dans des **clones de scratch** à `origin/develop` de chaque dépôt qu'il touche ou mesure (ege,
    eMapRender, dementia, et les éditeurs pour les vérifications à l'exécution), jamais dans les copies partagées ; `git pull --rebase`
    avant de pousser, jamais de `push --force`, push avec le `core.sshcommand` du dépôt ;
  - **le `cp.txt` de dementia se construit dans le clone** (`dependency:build-classpath` sur un dépôt Maven privé,
    `-Dmaven.repo.local=…` et `-Dmaven.repo.local.tail=~/.m2/repository`, la méthode des labos en 8.10), **jamais celui de la copie
    partagée** (8.9) ; le journal du jeu doit montrer une ligne que seul le nouveau code écrit et aucun shader hérité supprimé chargé ;
  - installation dans `~/.m2` seulement depuis l'arbre poussé, dans l'ordre du build (ege, eMapRender, dementia), l'heure notée dans
    les faits (la session ewol construit contre `~/.m2` ; incident de 23 h 37 en 8.10) ;
  - fichiers de dementia que les deux sessions touchent (`GameSceneWidget`, `InsetRenderer`, `HudRenderer`, `lab/LabView`,
    `MainMenuWindow`) : les commits de R4.5 passent entre les siens, rebasés juste avant de pousser ; si elle a du travail non poussé sur
    ces fichiers, attendre ou s'accorder par l'utilisateur ;
  - ege (R4.4a) : la session ewol y commet aussi (adoption de ses lots) : un commit, rebasé ; eMapRender ne dépend pas d'ewol : R4.4b
    est libre ;
  - le lot de mise en page d'ewol passe les widgets en pixels logiques : les rectangles des `SceneView` restent en pixels du
    framebuffer, à vérifier avec une échelle d'interface différente de 1 dès qu'il est fusionné (`RENDER_R4.md` §6).

## 6. Vérifications

- **Images de dementia** : `tools/reference-images.sh compare`, compte exact (`REF_FUZZ=0 REF_MAX_PIXELS=0`), avant et après chaque
  commit de comportement, plus `village_day` et `night_fog` sous `-Dgale.debug=true` + `MESA_DEBUG=1` pour les sous-lots visibles ; un
  écart : l'image de différence, une classe par groupe de pixels (§3.7), l'ablation qui le prouve.
- **Tests sur le périphérique nul** dans dementia et eMapRender, sur le modèle de `SkyRendererTest` et `FogRendererTest` : dessins
  dans une passe, blocs aux décalages de la réflexion, état des pipelines, sets refaits à la génération, `release` par
  `destroyLater`, pas de dessin sans passe. Ils exigent les sorties des shaders natifs (`-Dexec.skip=true` les fait échouer).
- **Sonde** (non commise) : état appliqué par dessinateur, façade contre API (mélange, facteurs, constante, culling, profondeur,
  décalage) ; restitutions par frame.
- **Cartes d'ombre** relues texel par texel (R4.5b), comme en 8.3.
- **Éditeurs** à l'exécution (R4.4a si `ShapeRenderer` les touche, R4.4b) ; **labos** : labo de carte par `smoke.sh --lab`, labo
  d'armes par ses 6 captures (R4.5e).
- **`scene-check`** d'ege pour R4.4a, GL et Vulkan ; **banc 3D** de dementia pour R4.5f.
- Lancés sous `lourd -c`, sorties dans des fichiers ; jamais le jeu ni les éditeurs hors de leurs scripts (Xvfb à soi).

## 7. Risques

- **Parité des pixels.** (1) L'arrondi [0, 1] aux contacts, aux faces confondues et sous les décalques (§3.7) : attendu en R4.5c,
  règle de Q-R4-6. (2) L'état du pipeline doit égaler celui de la façade, mélange laissé par ewol compris (le terrain et les lampes
  dessinés après `handToFacade()`) : la sonde, pas les images, le prouve (8.4). (3) `CONSTANT_ALPHA` : mêmes facteurs pour la
  couleur et l'alpha que `glBlendFunc`, même constante par groupe, même ordre de groupes : les images comptent l'alpha. (4) Le
  brouillard sur une profondeur à quelques unités près : mesuré par ablation. (5) MSAA : rien ne change sous GL (la cible est sur
  l'API depuis le pilote 3) ; sous Vulkan, profondeur résolue par l'échantillon 0 contre le blit de GL, couleur résolue par chaque
  pilote : une tolérance pour `night_fog_msaa`. (6) Échantillonneurs : l'atlas des imposteurs et la texture du mode `TEXTURE` gardent
  le `samplerDesc()` de la façade. (7) `lampPalette` : varyings aplatis sans changer l'arithmétique (§3.4), 25 emplacements.
- **`lampPalette`, résumé** : include sans préfixe, uniforms inconnus, varyings en tableaux, `in_dynamic[]` en std140, indexation
  dynamique des cartes ; chacun a sa réponse en §3.4 ; ce qui reste est la limite de composantes, vérifiée à la création.
- **Performance et restitutions.** Les restitutions par frame **ne baissent pas** avec R4.4 et R4.5 tant qu'ewol dessine par la
  façade : chaque passe de l'API qui se ferme en compte une (8.8), et la frame en garde autant (`village_day` 4 : trois cascades et la
  vue ; `night_fog` 5 : plus le brouillard ; `range` 9 : plus deux vignettes et leur brouillard). La ligne « R4.4, R4.5 : les passes
  d'ombre reviennent à 0 » de `RENDER_R4.md` §3.8 se lit donc ainsi ; elles tombent à 0 avec R4.2, ou à 1 par frame avec une
  restitution paresseuse dans gale (8.8, remède (b)), sans effet sur les pixels. Chaque restitution est un diff du suivi d'état, de
  l'ordre de la microseconde. Sur le CPU, le chemin de l'API retire les appels d'uniforms par nom (≈ 49 sites, dont des boucles de
  lumières par tronçon) et ajoute une copie de `Draw` par dessin (≤ 1,5 Ko) : à mesurer en R4.5c (temps d'enregistrement de la vue,
  `village_day` et `range`). Les formes du combat passent par l'anneau : sa taille suit le combat (`range_impacts`). Sous Vulkan,
  pipelines faits au premier dessin (à-coup), gardés par le cache disque de gale.
- **Équité et déterminisme** (`dementia/CLAUDE.md`, `doc/RULES_RENDER.md`). La simulation ne dépend jamais du rendu : aucun sous-lot ne
  touche les paquets de simulation, d'IA ou de télémétrie ; la frame sortie du widget (R4.5f) ne doit pas les faire atteindre une
  classe de rendu (`SkyIsolationTest`, `ModeIndependenceTest` restent verts, le coureur sans tête aussi). Les effets sur le brouillard
  se fondent avec le brouillard dessiné : le fondu reste calculé sur le CPU, au tick, et `over` reste après le brouillard. Une
  explosion ne cache jamais un combattant longtemps, une fumée ne dépasse pas 55 % : ces plafonds sont des valeurs du CPU, mais un
  mélange « proche » (`ALPHA` au lieu de `CONSTANT_ALPHA`) changerait l'opacité vue : états égaux au facteur près. Le voile sous l'eau
  reste uniforme, monte avec la profondeur jusqu'à un plafond de 0,45, sans brouillard de distance. La lisibilité de nuit tient aux expressions du bloc « Surface light » :
  copiées au caractère près (`ShaderResourcesTest`, `SurfaceLight`, `NightReadabilityTest`). Les vignettes restent au champ de tir,
  sans ombre comme aujourd'hui. Les lumières brèves restent filtrées sur le CPU (entendues et en vue). Les captures restent
  déterministes (deux dessins égaux sous llvmpipe, deux tirages égaux sous lavapipe) et ne lisent pas l'horloge murale.
- **Couplage avec ewol** : la frame dépend jusqu'à R4.2 de l'état qu'ewol laisse et rend ; le contrat de passes de §4.2 est à écrire
  avec la session ewol avant que R4.2 fige le sien ; pixels logiques (§5).
- **Couverture** : voile, lunette, labo de carte hors des six images (Q-R4-10) ; le mode `TEXTURE` du jeu inconnu (R4.4b vérifie).
- **Build** : eMapRender exigera `glslc` et `spirv-cross` comme ege et dementia (`init-maven-repo.sh` sans eux : `-Dexec.skip=true`,
  sans sorties natives).

## 8. Questions

| # | Question | Options (recommandation d'abord) |
|---|---|---|
| Q-R4-6 | Les sous-lots qui passent des surfaces du jeu à l'API (R4.5c surtout, puis R4.5d et R4.5e ; R4.4b dans les éditeurs) changeront des pixels par l'arrondi [0, 1] accepté pour ege (8.7, 8.9). Quelle règle ? | **(a) par sous-lot** : compte exact, chaque pixel rangé dans une classe (contact, faces confondues, décalque, brouillard) par ablation dans le scratch, montré à l'utilisateur ; après son accord, les références réenregistrées dans un commit à part de dementia, si bien que le filet revient à 0 px pour le sous-lot suivant. (b) une seule fois, à la fin de R4.5 : entre-temps le filet ne tient plus à 0 px et une régression se cache parmi les écarts attendus. (c) une passe de l'API en [-1, 1] sous GL pour garder 0 px : rouvre Q-R4-2, GL et Vulkan ne dessineraient plus la même profondeur. |
| Q-R4-7 | Le brouillard : passe de dementia ou passe `AFTER` du graphe d'ege (`RENDER_R4.md` §3.1 le plaçait en `AFTER`) ? | **(a) il reste une passe de dementia** (`SceneTarget`, `FogRenderer`, sur l'API depuis le pilote 3), appelée par le propriétaire de la vue après `renderAfter`, avec `over` dans sa passe : rien ne bouge de ce qui est déjà juste et à 0 px, rien à ajouter au pool d'ege. (b) un engine de dementia déclare une passe `AFTER`, la cible de la scène entre dans le pool (`TargetSpec` avec échantillons et cible de résolution, à ajouter à ege) : validation du graphe et générations d'ege pour un seul lecteur, plus de code dans ege pendant que la session ewol y commet. |
| Q-R4-8 | Un banc 3D de dementia sans ewol, première configuration sous Vulkan ? | **(a) oui, R4.5f** : la frame 3D sortie du widget, une application de test et `tools/scene-bench.sh`, comme `scene-check` : premier dessin du jeu sous Vulkan sans attendre R4.2, tolérances GL / Vulkan de la 3D mesurées avant d'y ajouter l'interface ; la frame découpée sert aussi R4.2. (b) non : attendre R4.2, puis `reference-images.sh --backend vulkan` d'emblée (les écarts de l'interface et de la 3D arrivent ensemble). |
| Q-R4-9 | Un repli de la façade dans les dessinateurs de dementia ? | **(a) aucun** : le build de dementia exige déjà `glslc` et `spirv-cross` (`shader-check` à `validate`) ; un programme natif qui ne charge pas est une `ERROR` et rien n'est dessiné, comme le kit de labo (R4.3g) ; les shaders hérités sont supprimés dans le commit qui les porte, le cliquet descend d'autant. Conséquence : un jar de dementia fait avec `-Dexec.skip=true` n'a plus de 3D. (b) le repli d'ege (hérité sous GL) : garde la façade, les shaders hérités et `ShaderAssembler` jusqu'à la fin de R4 pour un cas que le build empêche déjà. |
| Q-R4-10 | Des scènes de référence pour ce que les six ne voient pas ? | **(a) deux scènes de plus, enregistrées avant R4.5d sur le code d'avant** : `scope` (la lunette : projection de l'arme, `ScopeOverlay`) et `underwater` (le voile, plafonné à 0,45 par équité) ; elles servent aussi les tolérances de R6.10. (b) des captures avant / après dans le scratch, par des scènes hors dépôt ou `smoke.sh`, refaites par chaque sous-lot : pas de filet durable. |

**Décisions de l'utilisateur (2026-12-05) : les cinq recommandations.** Q-R4-6 (a) à chaque sous-lot, compte exact, chaque pixel rangé dans une classe et montré, puis les références réenregistrées dans un commit à part de dementia après accord ; Q-R4-7 (a) le brouillard reste une passe de dementia ; Q-R4-8 (a) le banc 3D sans ewol (R4.5f) est la première configuration sous Vulkan ; Q-R4-9 (a) aucun repli de la façade dans les dessinateurs de dementia, les shaders hérités supprimés quand ils sont portés ; Q-R4-10 (a) les scènes `scope` et `underwater` ajoutées, enregistrées avant R4.5d sur le code d'avant.

## 9. Faits

Chaque sous-lot écrit ici ses commits, ses écarts avec ce texte, ses comptes de pixels (exacts), ses restitutions, ses cliquets et ce
que le suivant doit savoir, comme `RENDER_R4.md` §8.

### R4.4a : ce qu'ege donne d'abord (2026-12-05)

**Commits** (ege, `develop`, poussés ; chacun laisse la suite d'ege verte) :
- `9b0b0ac` `Light.range` : `float range` à l'offset 72 de `ege:lights.glsl` (la structure reste de 80 octets), écrit par `LightBlock` (0 pour une lampe absente), recopié par `EngineLight` (soleil, lampes proches, portée propre ou `lightRange`) ; par défaut 0 = aucune portée donnée.
- `8683b2c` `DrawExtras` (`names()`, `version()`, `write(DrawWriter)`) et `ComponentRender.setDrawExtras`, pris par les 7 composants de maillage ; `MeshDrawer.Request.extras(...)`. Programme accepté ou refusé par `names()` (un nom étranger au bloc Draw / aux constantes que les extras ne déclarent pas refuse le programme, vers la façade ; le refus est par requête, pas mis en cache au chargement) ; blocs aux décalages de la réflexion ; `version()` inchangée = rien de réécrit ; nom absent du programme ignoré.
- `56b0842` `ShapeRenderer` : `fadedLines` / `fadedTriangles` en `CONSTANT_ALPHA` (`setBlendConstant(0, 0, 0, fade)` après `setPipeline`) ; une pipeline et une seule par groupe (topologie, test, écriture, mélange) ; le test sans écriture de profondeur existait déjà.
- `e17cec3` `RenderOptions` : `Environement.render(delta, view, pass, options)`, `RenderOptions.engines(noms...)`, `.withoutShadows()`, `Environement.getRenderOptions()`, `RenderContext.setShadows`.

**Écarts avec le texte** : (1) l'acceptation de `DrawExtras` se décide par requête, non au chargement du programme (le refus est mis en cache par programme, les extras sont par composant). (2) Le « test sans écriture de profondeur » de `ShapeRenderer` n'a rien demandé : la clé de pipeline le portait déjà ; seul le mélange a été ajouté. (3) ~~Une vue sans ombres ne ferme pas la façade~~ : corrigé à la revue, un repli de la façade écrit zéro lanceur. (4) Un nom de moteur qu'aucune étape ne porte est signalé une fois (WARN) et ne dessine rien.

**Pixels** (tout au pixel près, aucune référence réenregistrée) :
- scene-check hérité et natif : 4 scènes, 0 px chacune ;
- scene-check `--backend vulkan` : 4 scènes dans leurs tolérances (comptes identiques à ceux de R4.3h), 0 message de validation (8 exécutions, « validation: 0 message from the instance to its destruction ») ;
- dementia, 6 scènes (`REF_FUZZ=0 REF_MAX_PIXELS=0`) : 0 px chacune, depuis un clone scratch dont `target/cp.txt` nomme l'ege de cet arbre (dépôt Maven privé, `maven.repo.local.tail` = `~/.m2`), jamais le `cp.txt` partagé ;
- captures des éditeurs : non faites, `ShapeRenderer` n'est utilisé ni par eMapFactory ni par eMapFactoryZeroK, le changement est additif (mélange par défaut inchangé).

**Cliquets et suite** : cliquet de façade d'ege 61 / 2 inchangé ; suite d'ege 324 tests verts (306 avant, +18), en une fois, sur l'arbre final. `-o compile -Dexec.skip=true` de eMapRender, eMapFactory, eMapFactoryZeroK, dementia, eArchi/lab et des exemples d'ege : tous verts.

**Ce que R4.4b doit savoir** :
- `Light.range` n'est lu par aucun programme d'ege : seuls ceux de eMapRender le liront (`in_lights[i].range`, 0 = pas de portée). `EngineLight` donne à une lampe locale la portée qu'elle porte, sinon celle du moteur ; 0 = illimité (`range <= 0 || d < range`).
- Un `DrawExtras` écrit dans le bloc Draw : le bloc persiste d'un dessin à l'autre, donc ne changer `version()` que quand une valeur change ; un nom que le programme ne déclare pas est ignoré, un nom de Draw/push étranger que les extras ne déclarent pas refuse le programme ; des extras qui déclarent un nom qu'ege écrit lui-même (membre de `Draw` ou des push constants d'ege, bloc de la vue) sont refusés (un WARN, la façade dessine).
- Les incrustes de dementia : `RenderOptions.engines(EngineSkybox.ENGINE_NAME, EngineRender.ENGINE_NAME).withoutShadows()` ; pas de `renderAhead` pour elles (elles ne font pas partie de la paire) ; elles utilisent la carte factice faite par le `renderAhead` de la vue principale, plus tôt dans l'image.
- `ShapeRenderer.fadedLines(...)` : le facteur est un état dynamique (`setBlendConstant`) ; NaN est le marqueur interne de « non fondu », ne pas le passer.

**Revue** (2026-12-05, ege `b868d70`..`15c1e3c`, poussés ; chaque commit laisse la suite verte) :
- Une vue sans ombre : un repli de la façade n'écrivait pas `in_shadowCasterCount` (`ShadowRender` sortait sur un moteur nul) et montrait les ombres de la vue principale ; il écrit désormais 0 (`b868d70`, `ShadowRenderTest`). `wants("shadow")` est faux pour de telles options, l'étape de vue du moteur d'ombres ne tourne plus (elle refaisait les cartes pour la caméra de l'incruste et vidait `drawnAhead` de la vue principale ; `0e34c7a`, test : la matrice de la cascade reste la même instance). `RenderOptions` copie les noms (doublon accepté, nul refusé avec une raison ; `a185577`).
- `range` : 0 = illimité (`range <= 0 || d < range`), écrit dans §2.1, `lights.glsl` et `ege/CLAUDE.md` (qui disait « n'affiche rien »). La portée de la lampe (> 0) l'emporte sur celle du moteur pour le choix des lampes d'un objet et pour la valeur écrite (§9 et le code s'accordent ; `97b1e25`, test `TestEngineLightNearest`).
- `DrawExtras` : des extras qui nomment ce qu'ege écrit (membres de `Draw` et des push constants d'ege, bloc de la vue) sont refusés avec un WARN, la façade dessine ; le writer lève aussi (`aa11b7b`, tests). Plus d'allocation par dessin pour `Request.extras` ni pour `accepts` (réponse gardée par identité des extras ; `3b502ab`, test : `names()` n'est plus lu). Le journal de chargement dit qui dessine par quelle voie quand un programme a des uniforms étrangers (`b373ce6`). Test de la remise à vrai des ombres du contexte après une vue qui échoue (`15c1e3c`).
- Vérifié : suite d'ege 334 tests verts (324 + 10), cliquet 61 / 2 inchangé ; scene-check hérité et natif (GL) 4 scènes à 0 px, `--backend vulkan` 24 verdicts sur 24 dans leurs tolérances (hérité et natif), 0 message de validation ; dementia 6 scènes à 0 px (clone scratch, `cp.txt` sur le dépôt Maven privé de cet ege, queue `~/.m2`) ; `-o compile -Dexec.skip=true` d'eMapRender, des deux éditeurs, de dementia, d'eArchi/lab et des exemples d'ege verts.

### R4.4b : eMapRender sur l'API (2026-12-05)

**Commits** (eMapRender, au-dessus de `develop` `994aa6f`, poussés après l'accord de l'utilisateur, voir plus bas ; chacun laisse la suite verte) :
- `b91fb91` `terrainNative.*` et `basicTexturedNative.*` + le `pom` (`shader-check` à `validate`, `shader-build` à `compile`, copiés d'ege ; `-Dexec.skip=true` : aucune sortie native).
- `73d1077` `ComponentRenderTerrain` et `ComponentRenderMeshTextured` par le `MeshDrawer` ; `TerrainExtras` ; `TerrainLights.fill` / `setExtras` ; `MapScene.setTerrainExtras` / `getTerrainExtras` ; lanceur d'ombre par l'API (`ComponentTerrainGeometry.renderShadowDepth(ShadowDepthDraw)`) ; `ComponentTerrainTexture.getGpuTexture()` / `getSamplerDesc()` ; troisième compteur du cliquet ; `CLAUDE.md` ; `TerrainRenderApiTest`.
- `bfb2e79` suppression de `terrain.vert/.frag` et de `TerrainShaderAssemblyTest`.

**Réponse à la question du mode `TEXTURE`** : le jeu n'y est jamais. Aucun `.emap` n'est dans les dépôts de dementia ni des éditeurs (le seul, `eMap/src/test/resources/golden/v1/sample.emap`, est un fichier de test du format) ; les quatre générateurs de cartes de dementia (`LabGround`, `ProceduralMap`, `MagmaTestMap`, `RangeMapGenerator`) écrivent `RenderMode.COLOR_PER_FACE`, et aucun code de dementia ne lit `RenderMode.TEXTURE`. Seuls les éditeurs y arrivent (`StartupDialog`, bouton « Texture » / « Demo », ou un projet qui porte `renderMode: TEXTURE`). `basicTextured*` ne concerne donc que les éditeurs ; un jeu qui chargerait une carte `TEXTURE` passerait par `basicTexturedNative` sans rien changer à son code.

**Écarts avec le texte** :
1. `terrainNative.frag` déclare son propre bloc `Draw` (`struct Light` de la même disposition qu'`ege:lights.glsl`, `range` à 72, puis `in_ambient`, `in_sunCount`, `in_lightCount`) : `ege:lights.glsl` déclare tout le bloc et ne laisse pas ajouter de membres ; le build refuse les tableaux entre étages, le fragment reconstruit ses varyings à plat. Le terrain garde sa règle (portée 0 = pas de lumière) : les soleils sont écrits avec `range` 0, les lampes avec leur portée utile (`TerrainLights.localReach`), jamais la valeur « 0 = illimité » d'ege.
2. Un seul `TerrainExtras` par `TerrainLights` (donc par carte), pas un par tronçon : le `MeshDrawer` décide l'acceptation du programme par identité des extras, un objet par tronçon aurait refait la décision 25 à 96 fois par image. Les nombres de lumières du tronçon s'y écrivent par `update(suns, lights)`, la `version()` ne bouge que s'ils, l'ambiance ou la version de l'appelant changent. Les `Light` d'ege sont gardés et refaits quand `version` / `sunVersion` changent (pas d'allocation par dessin).
3. `ComponentRenderTerrain` a deux constructeurs : `(vert, frag, lights)` (programme hérité de l'appelant : par l'API s'il est accepté, par la façade sinon ; le même couple sert aux deux) et `(vertHérité, fragHérité, vertNatif, fragNatif, lights)`. Le défaut de `MapSceneBuilder` est `(null, null, terrainNative.*)` : **pas de jumeau hérité, donc pas de repli** (`terrain.*` est supprimé) ; si le natif ne charge pas (build sans `glslc`), rien ne se dessine et un `WARN` le dit (`warnNoFallback`). `getProgram()` est paresseux (le programme de la façade n'est fait qu'au premier repli) et `null` pour le défaut.
4. Le repli de la façade garde `ShadowRender` d'ege et les 4 `OpenGL.` des cartes d'ombre (`activeTexture`, `bindTexture2D`) ; `updateAllFlags` passe par `flushFacadeFlags()` d'ege.
5. Le `ComponentRenderMeshTextured` à 2 `Uri` (`ApplScene:148` de eMapFactoryZeroK) restait valide dans `73d1077` : le même couple hérité servait à l'API et à la façade ; `MapSceneBuilder` lui donne les `basicTexturedNative.*` (4 `Uri`). **Corrigé par la revue** (voir « Revue » plus bas) : le constructeur à 2 `Uri` ne donne plus de programme à l'API, la façade le dessine comme avant R4.4b.
6. Couverture des tests plus étroite que la liste du texte : `TerrainRenderApiTest` (périphérique nul, **programmes natifs réels du build**) couvre le programme accepté avec les extras, ses valeurs aux décalages de la réflexion (ambiance, `in_sunCount` 1, `in_lightCount` 2, `range` 0 du soleil et la portée de la lampe), la `version()` (valeur de l'appelant, ambiance), le refus d'un programme à uniform inconnu puis son acceptation par `setTerrainExtras`, et le programme texturé avec sa texture au set 1 ; `MapSceneTest` et `ComponentTerrainGeometryTest` suivent. **Pas couverts** à l'époque : le lanceur dans chaque cascade et les composants eux-mêmes (la revue les couvre : `TerrainComponentApiTest`, un VAO envoyé au périphérique nul par `ResourceManager.setRenderDevice` + `updateContext()`), et un programme hérité au set 1 (aucun ne passe par eMapRender en natif).
7. Les tests qui chargent un programme natif d'eMapRender sur le périphérique nul veulent `Gale.init()` (le `gale:view_scene.glsl` de la bibliothèque `gale`) avant `EMapRender.init()` ; sans lui : « include not found: gale:view_scene.glsl ».

**Cliquets** : `OpenGL.` 5 → 3, `GlInterop.` 0, caché 24 mesuré (21 dans le repli de `ComponentRenderTerrain`, 2 dans `WaterPlane`, 1 dans `ComponentTerrainGeometry`) ; exacts, un compte au-dessous du plafond échoue. Suite d'eMapRender : 88 tests verts, en une fois (le « 89 » écrit d'abord était faux ; 92 après la revue, voir plus bas).

**Pixels** (compte exact, `REF_FUZZ=0`, aucune référence réenregistrée ; avant = eMapRender de `origin/develop` installé dans un dépôt Maven privé, après = la branche, installée dans un autre ; ege, gale, ewol de `~/.m2` dans les deux, le `cp.txt` du clone scratch de dementia nomme le dépôt privé et sa queue `~/.m2`, jamais le `cp.txt` partagé) :
- dementia, 6 scènes `compare` : **0 px chacune**, avant et après. Son terrain est refusé par le `MeshDrawer` (ses uniforms « Surface light » ne sont nommés par personne) et dessiné par la façade, ligne `INFO` du journal : `DATA:terrain.vert + DATA:terrain.frag: drawn through the facade (its uniforms [in_fillDirection, in_groundAmbient, in_heldLight, in_dynamicCount, in_surfaceSet, in_body, in_toLight, in_skyAmbient, in_fillColor, in_directColor, in_shadowStrength, in_dynamic, in_bodyLift] are not ege's, and no DrawExtras of the caller names them)`.
- scene-check d'ege (inchangé) : 4 scènes, 0 px.
- labo de carte (`smoke.sh --lab`, `building` et `roofless`) : 270 à 275 px entre avant et après, **le même ordre que le bruit d'une exécution à l'autre** (avant contre avant 405, après contre après 398) : le labo n'est pas déterministe au pixel (ce n'est pas une des six images) ; son terrain est celui de dementia, par la façade dans les deux cas.
- éditeurs (eMapFactory, Xvfb à soi, `-Dgale.debug=true`, `MESA_DEBUG=1`, harnais `ScriptedEditor` hors dépôt, deux exécutions de chaque côté : avant contre avant et après contre après, 0 px partout, donc déterministe ; aucune erreur GL au journal ; `basicTexturedNative` confirmé « drawn through the render API (native dialect) ») : mode texturé en vue finale, fil de fer, normales, normales + fil de fer, retour à la vue finale : **0 px** ; carte en couleur unie, vue finale et fil de fer : **0 px** ; mode texturé **avec le plan d'eau : 6 px** (écart maximal de 30 niveaux sur un canal ; positions 776,754 ; 839,924 ; 1217,1266 ; 1237,1280 ; 1267,1291 ; 540,1298 de la capture de 1700 × 1300, image `/tmp/claude-1000/-home-edupin-dev-perso-jatria-soft/34ee20dc-f3de-4de9-acf5-83b170dfb793/scratchpad/r44b/diff_ed_tex_water.png`).
  - Classe : **contact** (le terrain par l'API en profondeur [0, 1], le plan d'eau de la façade en [-1, 1] : le pixel de la ligne où l'eau coupe le terrain passe du côté eau au côté terrain, ou l'inverse). Ablation, mode texturé, niveau d'eau changé (captures dans `/tmp/claude-1000/-home-edupin-dev-perso-jatria-soft/34ee20dc-f3de-4de9-acf5-83b170dfb793/scratchpad/r44b/out_ed_ab_b` et `out_ed_ab_n`, images de différence dans `/tmp/claude-1000/-home-edupin-dev-perso-jatria-soft/34ee20dc-f3de-4de9-acf5-83b170dfb793/scratchpad/r44b/diffs`) : eau au-dessus de tout le terrain (1000) **0 px**, au-dessous (-1000) **0 px** ; eau qui coupe le terrain, niveaux 2, 4, 6, 8, 10, 12 : 9, 9, 4, 8, 1, 5 px, tous sur la ligne de coupe. Sans eau, le terrain seul : 0 px. Ni faces confondues, ni décalque, ni brouillard dans les éditeurs.
- `-o compile -Dexec.skip=true` d'eMapFactory, d'eMapFactoryZeroK, d'eArchi, d'eArchi/lab (contre le dépôt privé de cet eMapRender) : verts ; dementia compile aussi (sans `-Dexec.skip`).

**Décision de l'utilisateur (2026-12-05, Q-R4-6 (a))** : les 6 px (jusqu'à 9 sur un autre niveau d'eau) acceptés : contact eau / terrain dans le mode texturé des éditeurs (terrain de l'API en [0, 1], `WaterPlane` encore à la façade en [-1, 1]), rien dans le jeu ; ils disparaissent quand `WaterPlane` passe à l'API (R4.6). Aucune référence n'est à réenregistrer (dementia reste à 0 px ; les éditeurs n'en ont pas).

**Revue** (2026-12-05, eMapRender `32c4827` à `29b2ddd`, au-dessus de `bfb2e79`, poussés ; scratch `/tmp/claude-1000/-home-edupin-dev-perso-jatria-soft/34ee20dc-f3de-4de9-acf5-83b170dfb793/scratchpad/fix44b`, dépôt Maven privé : ewol de `origin/develop` + `emaprender` ; `ege`, `gale`, le reste de `~/.m2`) :
- **Terrain de l'éditeur ZeroK, mode `TEXTURE`** (`ComponentRenderMeshTextured` à 2 `Uri`, `ApplScene:148`, programme hérité `basicTextured`) : par l'API depuis `73d1077` ; harnais `ScriptedEditor` adapté à ZeroK (hors dépôt), Xvfb à soi, `-Dgale.debug=true`, `MESA_DEBUG=1`, `-Xmx2g`, deux exécutions de chaque côté (0 px entre elles, déterministe), eau aux niveaux 5 et 12. `994aa6f` contre `bfb2e79` : vue finale, fil de fer, normales, normales + fil de fer, retour à la vue finale, carte en couleur unie : **0 px** ; **avec l'eau : 6 px (30 niveaux), 6 px au niveau 5, 5 px au niveau 12** (le contact eau / terrain déjà vu dans eMapFactory, mais l'accord de l'utilisateur ne couvrait que eMapFactory). Choix : le constructeur à 2 `Uri` reste à la façade (`this(vert, frag, null, null)`, aucun programme donné à l'API ; le constructeur à 4 `Uri` de `MapSceneBuilder` garde le natif). `994aa6f` contre le correctif : **0 px partout**, eau comprise (deux exécutions) ; le journal ne montre plus que `terrainFlat` et `wireColorNative` par l'API, `basicTextured` par la façade. eMapFactory (4 `Uri`, `basicTexturedNative`) : `bfb2e79` contre le correctif **0 px**, eau comprise (les 6 px acceptés par l'utilisateur sont donc inchangés, jusqu'à R4.6).
- **`beforeDraw` appelé deux fois** : un tronçon que le dessinateur accepte puis refuse passait deux fois par `TerrainLights.beforeDraw` (chemin de l'API, puis chemin de la façade), ce qui fausse le compte des balayages. `render()` l'appelle une fois, avant les deux chemins. Test : `sweep()` vaut 1 après un dessin refusé (sans le correctif : 2).
- **Lanceur d'ombre du terrain réservé à l'API** : avec un ege construit `-Dexec.skip=true` (pas de `depthPassNative`), le terrain ne projette aucune ombre, sans repli par la façade ; noté dans `eMapRender/CLAUDE.md` à côté de `setTerrainCastsShadow`. Pas de code.
- **Tests des composants** (`TerrainComponentApiTest`, périphérique nul, 4 tests ; suite : 92 tests verts, en une fois, `lourd`) : le VAO envoyé décrit les flux 0, 2 et 3 (le 1 vide, pas d'index, 36 sommets) et `ComponentRenderTerrain` le dessine avec `in_sunCount` 1, `in_lightCount` 2 et l'ambiance ; `setDrawExtras` et `update()` prennent effet (programme étranger refusé, puis accepté par `setExtras`, valeurs réécrites) ; un dessin refusé compte un seul `beforeDraw` (le repli de la façade sous `FacadeMode.NONE`) ; le lanceur dessine une fois par cascade (`EngineShadow.renderMaps` par réflexion, un `drawInfo()` factice). **Mordant**, par casses faites dans le scratch et non commitées : `beforeDraw` remis dans le chemin de l'API, `sweep()` 2 au lieu de 1 ; `setDrawExtras` retiré, deux tests rouges (0 dessin) ; `extras().update(…)` retiré, deux tests rouges (`in_sunCount` -1) ; `draw.draw(…)` du lanceur retiré, 0 dessin au lieu de 3 ; `drawsThroughRenderApi()` à `false`, rouge ; `setNormals` retiré du VAO, flux 2 vide, rouge.
- **Commentaires** : « `terrain.frag` » devient `terrainNative.frag` (`TerrainLights` ×3, `TerrainLightSeamTest` ×2).
- **Pixels après la revue** (compte exact, 0 px partout, rien de réenregistré) : dementia, 6 scènes `compare` : **0 px chacune** avec `emaprender` de la revue et l'ewol d'avant `d1d3f9a` (cp.txt du clone scratch : jar de `emaprender` et ewol du dépôt privé, le reste de `~/.m2`). Avec l'ewol de `origin/develop` actuel, `menu` donne 432 px (les coins arrondis des boutons, anti-crénelés par `d1d3f9a` d'ewol) **avec `bfb2e79` comme avec la revue, 0 px entre eux** : la référence `menu` retarde sur ewol, pas sur eMapRender (à réenregistrer par la session d'ewol, pas ici) ; les cinq autres : 0 px dans les deux cas. `-o compile -Dexec.skip=true` d'eMapFactory, d'eMapFactoryZeroK, de dementia, d'eArchi et d'eArchi/lab : verts.

**Ce que R4.5a et R4.5c doivent savoir** :
- Le terrain de dementia reste à la façade jusqu'à R4.5c : `MapSceneBuilder.terrainShaders(SkyScene.TERRAIN_*)` inchangé (`GameScene:169`, `LabScene:78`, `MainMenuWindow:554`), `getProgram()` non utilisé par dementia (il fait ses programmes par `ShaderAssembler.program`, qui partage le cache de gale). Pour le passer à l'API : un jumeau natif de ses shaders (le bloc « Surface light » en `Draw`) et `MapScene.setTerrainExtras(DrawExtras)` dont `names()` couvre les 13 noms de la ligne `INFO` ci-dessus ; les noms `in_ambient`, `in_sunCount`, `in_lightCount` sont ceux d'eMapRender, écrits avant ceux de l'appelant (une valeur de l'appelant de même nom les remplace) ; les noms qu'ege écrit (lumières, transformation, vue) sont refusés par le dessinateur, les lumières viennent du `Draw` d'ege.
- Le cliquet de dementia reprend le troisième compteur avec les motifs d'ege (copiés tels quels dans `FacadeRatchetTest` d'eMapRender).
- `MapScene.setTerrainExtras` ne fait rien sur une scène sortie de son environnement, ni pour une carte `TEXTURE` ; il vise les tronçons `COLOR_PER_FACE` et se donne sur le fil de rendu.
- `WaterPlane` reste à la façade (R4.6) : c'est lui, par sa profondeur en [-1, 1], qui montre l'écart de contact ci-dessus.

### R4.5a : la frame de dementia par `SceneView` (2026-12-05)

**Commits** (dementia, `develop`, poussés ; chacun laisse la compilation et les tests ciblés verts) :
- `cb1d38c9` la frame par `SceneView` : vue principale (`GameSceneWidget:prepare`, `onDraw`), arme, vignettes, labo de carte ; `renderAhead(vue)` / `render(delta, vue, passe)` / `renderAfter(delta, vue, passe)` ; `FogRenderer.composite(cible, vue, temps)` rend la passe **ouverte** ; `over` dans la passe du brouillard ou en fin de passe de la vue sans brouillard ; `GlBridge` (le seul endroit qui met une *vue* dans la pile de la façade ; le voile `UnderwaterView.draw:92-102` écrit aussi la pile, des matrices identité autour de son quad plein viewport, puis remet ce qu'il a trouvé : ce n'est pas une vue, et il part avec la façade) ; vignettes par `RenderOptions.engines(EngineSkybox, EngineRender).withoutShadows()` (`InsetRenderer.OPTIONS`), `InsetShadows` et son test supprimés ; `CombatRenderer.renderOverlay(…, vue, arme, …)` ; docs (`ARCHITECTURE.md`, `RULES_RENDER.md`).
- `af0f2d0f` troisième compteur du cliquet.
- **Revue** (corrections, dementia `develop`) : `5f4d6626` `TerrainCasters` supprimé ; `4b74485c` `setShadowed(false)` dans le `try` (`InsetRenderer.withoutShadows`) ; `de9d6f9e` `ShadowGate` et ses tests ; `03039c27` la scène à brouillard dans sa cible en `(0, 0, l, h)` ; `7c60c92a` `ENV_DELTA_MS` du labo ; `900aee82` et `28c4f42a` docs ; `6e9069e6` cliquet à 186. eMapRender `89fa552` : le repli de la façade du terrain écrit zéro lanceur.

**Écarts avec le texte** :
1. **Pas d'anneau pour les formes.** `beginFrame` (formes du combat, empaquetages) sort bien de la passe et tourne dans `prepare`, mais les dessinateurs envoient encore leurs tableaux par la façade au dessin : un anneau n'aurait aucun lecteur avant R4.5c.
2. **Une vue sans ombre ne suffit pas aux dessinateurs de dementia ni au terrain** (mesuré, pas supposé). `withoutShadows()` donne `null` aux composants d'ege ; deux chemins de la façade n'écrivent alors pas zéro lanceur : (a) les `ShadowRender` de `LitMeshRenderer` / `ObstacleRenderer` / `TreeRenderer`, qui tiennent le moteur d'ombre ; (b) le repli de la façade d'eMapRender (`ComponentRenderTerrain.renderThroughFacade:268-275` : sans moteur, `shadowed` est faux et `bindForRendering` n'est pas appelé), dont le programme garde les trois cascades de la vue principale. Réponses d'abord : `setShadowed(false)` sur `CombatRenderer`, `ObstacleRenderer` (et ses arbres) pendant les vignettes ; `inset/TerrainCasters` écrivait `in_shadowCasterCount = 0` sur le programme du terrain avant les vignettes. **Revue** : `TerrainCasters` est supprimé, le défaut étant corrigé à sa source (eMapRender `89fa552` : le repli appelle `bindForRendering(programme, moteur)` dès que `ShadowRender` existe, donc écrit zéro lanceur sans moteur, comme ege `b868d70` pour les composants d'ege ; test NullDevice `TerrainComponentApiTest.theFacadeWritesZeroCastersToAViewWithoutShadows`, qui échoue sans le correctif) ; le compte caché passe de 137 à 134. **`setShadowed(false)` repose sur ege `b868d70`** : c'est `ShadowRender.bindForRendering(programme, null)` qui écrit zéro lanceur (avant, il ne faisait rien sans moteur) ; sans ce correctif d'ege, les formes et les obstacles des vignettes gardent les cascades de la vue principale. **Attention au jar** : eMapRender garde la version `0.1.0` ; un jar d'avant `89fa552` dans `~/.m2` ramène environ **1518 px** sur `range` (l'ablation ci-dessous) : reconstruire eMapRender avant de comparer. **Ablations de la première version** (compte exact, `REF_FUZZ=0`) : sans `TerrainCasters` : `range` **1518 px**, `range_impacts` **644 px** (les ombres des arbres et des cibles sur le sol des vignettes, classe : ombre, pas une des classes de §3.7) ; sans `setShadowed(false)` : `range` **277 px**, `range_impacts` **8 px**. `setShadowed` part avec R4.5c (set 0 de la vignette écrit avec `Shadows.none()`). Avec le nouvel eMapRender, `range` et `range_impacts` restent à **0 px** sans `TerrainCasters`.
3. **Nom des vues** : `default`, `weapon`, `inset.side`, `inset.top`. Les vignettes dans une cible ont deux `SceneView` (même caméra et projection) : `(0, 0, l, h)` pour la scène dans la cible, le rectangle de la vignette dans la fenêtre pour le brouillard et `over`. **Revue** : la vue principale à brouillard a aussi ses deux vues (`GameSceneWidget.Prepared` : `inTarget` en `(0, 0, l, h)` pour `renderAhead`, `render`, `renderAfter` et le ciel, `inWindow` pour `composite`, `over` et l'arme) ; sans brouillard, la même. 0 px.
4. **Le labo de carte** (`LabView`) passe à `renderAhead` / `render` / `renderAfter` dans ce lot (§1.8 le disait) ; le reste de `LabView` et `LabPainter` attend R4.5e.
5. **Ce qui reste à la façade autour des vues** (non gardé par `facadeUsable()`, R4.5e et R4.2) : `getCameraMatrix`, `push`, `pop`, viewport, `clearFacadeView`, test de profondeur et effacement avant le HUD.

**Pixels** (compte exact, `REF_FUZZ=0 REF_MAX_PIXELS=0`, rien de réenregistré ; ewol de `origin/develop` construit dans un dépôt Maven privé, le reste de `~/.m2`, `cp.txt` du clone) : les **6 scènes à 0 px**, deux comparaisons de suite sur l'arbre final (et, après la revue, sur l'arbre de `6e9069e6` avec l'eMapRender de `89fa552`, ewol d'`origin/develop` en dépôt privé : 6 × 0 px, deux fois) ; `village_day`, `night_fog`, `range` sous `-Dgale.debug=true` + `MESA_DEBUG=1` : 0 px, mêmes lignes au journal qu'avant (le `WARN` `DATA:shadow/csm.glsl` existait déjà), aucune erreur GL. Vignettes : `range` les couvre (SIDE et TOP, avec brouillard : cibles 211×118 et 211×211) ; sans brouillard (carte `hamlet` en entraînement, `smoke.sh`, non déterministe au pixel d'une exécution à l'autre) : vérifié à l'œil avant / après, vignettes sans ombre. Labo de carte (`smoke.sh --lab`, `building` et `roofless`) : 291 à 409 px entre avant et après, **le bruit d'une exécution à l'autre** (avant contre avant 295, après contre après 406) ; l'image de différence n'a que l'heure murale « Read at … » de la boîte d'info.

**Revue** (2026-12-05, corrections du sous-lot, 7 points et les remarques) : (1) eMapRender, le repli de la façade du terrain écrit zéro lanceur, `TerrainCasters` supprimé ; (2) `setShadowed(false)` et la restitution dans le `try` d'`InsetRenderer`, testés ; (3) le cliquet caché voit les vertex arrays, `ResourceProgram`, `use()` et les accesseurs sans `get` : 186 ; (4) les tests de `setShadowed` (`ShadowGate`) ; (5) la vue principale à brouillard en deux vues ; (6) les remarques : liste par fichier, javadoc de `FogRenderer.composite` (l'appelant rend la passe à la façade), `GlBridge` et le voile, `ENV_DELTA_MS` du labo. Aucun pixel ne change : 6 × 0 px, rien de réenregistré.

**Restitutions et temps** (sonde `GlStateCache.handBackCount()` et `nanoTime` autour de `GameSceneWidget.onDraw`, non commise ; 40 frames de la capture, deux exécutions de chaque côté, médiane des frames 10 à 39, llvmpipe) : restitutions **inchangées** : `village_day` 4, `night_fog` 5, `range` 9. Temps de `onDraw` (dessin compris, llvmpipe étant synchrone) avant → après : `village_day` 54,8 / 56,8 → 56,0 / 56,6 ms ; `night_fog` 63,0 / 61,3 → 60,9 / 60,6 ms ; `range` 79,1 / 78,2 → 77,7 / 79,3 ms : pas de différence au-dessus du bruit (±2 ms).

**Cliquets** : `OpenGL.` **157 → 145** (`FacadeRatchetTest`, exact) ; `GlInterop.` 0 ; **troisième compteur 137** (imports de `gale.backend3d`, appels par nom de `ResourceProgram`, `ResourceColored3DObject`, motifs d'eMapRender) : `ShadingUniforms` 35, `LitMeshRenderer` 26, `ObstacleRenderer` 25, `TreeRenderer` 16, `InsetRenderer` 6, `LabPainter` 5, `CombatRenderer` 5, `UnderwaterView` 4, `TerrainCasters` 3, `GameSceneWidget` 3, `LabView`, `GlPrograms`, `TreeShadowCaster` 2 chacun, `ObstacleShadowCaster`, `CaptureRun` et `GlBridge` 1 (total 137 ; la liste d'origine avait oublié `ObstacleShadowCaster`) : bien au-dessus du « ≈ 90 » estimé (l'estimation de §1.1 ne comptait pas tous les imports ni les 35 de `ShadingUniforms`). Le compteur tombe avec R4.5c à R4.5e. **Revue** : 134 sans `TerrainCasters`, puis **186** avec un compteur plus strict (`FacadeRatchetTest`, plafond exact) qui voit aussi les mentions de `ResourceProgram`, `ResourceVirtualArrayObject` et `VertexArray` (avec `ResourceColored3DObject`), les `use()` et `unUse()` nus d'un programme, et les appels par nom sur un programme que donne un accesseur sans `get` (`x.program().uniformInt(…)`) : `LitMeshRenderer` 44, `ShadingUniforms` 37, `ObstacleRenderer` 35, `TreeRenderer` 28, `InsetRenderer` 6, `LabPainter` 5, `GlPrograms` 5, `CombatRenderer` 5, `UnderwaterView` 4, `ObstacleShadowCaster` 4, `GameSceneWidget` 3, `TreeShadowCaster` 3, `SkyScene` 3, `LabView` 2, `CaptureRun` 1, `GlBridge` 1 = 186. Une violation exprès (un `ResourceVirtualArrayObject`, `x.program().use()`, `p.use()`) fait échouer le test (187, 187, 188), rien de commis.

**Tests** : revue : `InsetWithoutShadowsTest` (les dessinateurs sans ombre pendant les vignettes, ombre rendue même quand une vue ou un dessinateur lève ; échoue avec `setShadowed(false)` hors du `try`), `ShadowGateTest` (une vue sans ombre ne donne aucun moteur à `ShadowRender` : zéro lanceur écrit, puis les lanceurs de la vue principale), `TerrainComponentApiTest` d'eMapRender, `FacadeRatchetTest` (+ les tests des nouveaux motifs). Premiers tests : ciblés (`FogRendererTest` + un test de la passe rendue ouverte, `InsetEnginesTest` réécrit pour `OPTIONS` : engines nommés, sans ombre, pas d'étape d'ombre, `FacadeRatchetTest` + 2 tests du compteur caché, `SceneTargetTest`) verts. Après la revue : **3477 tests, 7 échecs, les 7 connus** (`TreeFieldTest` ×5, `RangeMapGeneratorTest` sapin, `ProjectileCombatTest` feuillage : l'eFlora, sans rapport), rien d'autre ; `lourd mvn test`, une fois, sur l'arbre de `6e9069e6`. Première suite complète (`lourd mvn test`, une fois, 3469 tests) : **7 échecs, les mêmes sur `origin/develop` sans mon changement** (`TreeFieldTest` ×5, `RangeMapGeneratorTest.theGroveTargetIsShotThroughTheFoliageOfAFir`, `ProjectileCombatTest.theCoreOfAFoliageStopsShotsAndMissilesButAGrazeGoesThrough` : la simulation des arbres, sans rapport avec le rendu), à voir avec l'eFlora du dépôt.

**Ce que R4.5b et R4.5c doivent savoir** :
- Les dessinateurs lisent encore la pile de la façade, remplie par `GlBridge.feed(vue)` avant chacun (vue principale, vue de l'arme dans `renderOverlay`, vignettes) : R4.5c passe `SceneView` aux dessinateurs et supprime `GlBridge`, `setShadowed` (`ShadowReceiver`, `ShadowGate`) ; `TerrainCasters` est déjà parti.
- `over` est appelé après `renderAfter`, dans la passe de brouillard (`composite` la rend ouverte et fait `handToFacade()` avant) ou à la fin de la passe de la vue : R4.5d y met les lueurs et l'arme par `ShapeRenderer`, R4.5e les repères des vignettes ; le voile est dans `over` aussi.
- La vue de l'arme (`weapon`) existe (`GameSceneWidget:onDraw`) ; elle ne sert encore qu'à `GlBridge.feed` dans `renderOverlay` : R4.5d lui donne son set 0 et `clearDepth`.
- Les vignettes n'ont pas de `renderAhead` : elles prennent la carte factice faite par celui de la vue principale, plus tôt dans la même frame ; le terrain des vignettes reste à la façade jusqu'à R4.5c ; son repli écrit lui-même zéro lanceur (eMapRender `89fa552`).
- Mesurer les classes de pixels de R4.5c contre **cet arbre** (6 × 0 px) ; les ablations de §2 ci-dessus donnent la méthode.

### R4.5b : les lanceurs d'ombre de dementia par l'API (2026-12-06)

**Commits** (dementia, `develop`, un seul, poussé, au-dessus de `13fba9ab`, puis quatre de revue plus bas ; il laisse compilation et tests ciblés verts) : `8802dac3` `TreeShadowCaster` et `ObstacleShadowCaster` lancent par l'API, le cliquet à 182, `ShadowCastersApiTest`, une ligne de `doc/ARCHITECTURE.md`. Rien n'est changé dans gale (hors ce texte), ege, eMapRender, loader3d, eFlora, les éditeurs.

**Ce qui est fait** :
- `ObstacleShadowCaster` répond `drawsThroughRenderApi()` et donne à `ShadowDepthDraw.draw` les flux et l'index de `ResourceVirtualArrayObject.drawInfo()` (`SEPARATE_STREAMS`, `UINT32`, triangles, transformée identité) : aucun buffer de plus, ceux que le VAO a faits à `updateContext()`.
- `TreeShadowCaster` fait de même pour chaque cellule de `TreeRenderer` : un `GpuBuffer` par `Packed`, fait hors de toute passe dans `TreeRenderer.prepare` (`LitMeshRenderer.upload`, avant la passe d'ombre), `BufferUpdate.STATIC`, refait quand la cellule est reprise (l'ancien en `destroyLater`) ou que le périphérique change (`prepare` rappelle `upload` sur les cellules dessinées à chaque frame : un test de pointeur chacune), rendu avec le dessinateur (`release`). Disposition `LitMeshRenderer.LAYOUT` : un flux entrelacé de 40 octets, position 0, normale 2, couleur 3, celle du `VertexArray` de la façade.
- `renderShadowDepth()` des deux (méthode de la façade) est vide ; `Packed.vertexArray()` n'a plus de lecteur et part.

**Écarts avec le texte** :
1. **Les arbres envoient le sommet entier** (10 flottants), pas la position seule : R4.5c a besoin du même buffer pour la passe éclairée (`LAYOUT` est déjà celui qu'il lui faut) et un envoi de positions seules aurait coûté une copie de plus par reprise. Jusqu'à R4.5c, chaque cellule reprise part deux fois (façade pour le dessin éclairé, API pour l'ombre).
2. **Pas de repli de la façade** (Q-R4-9 (a), comme les autres lanceurs de l'API d'ege) : avec un jar d'ege construit `-Dexec.skip=true` (sans `depthPassNative`), arbres et obstacles ne projettent plus d'ombre. Un `GpuBuffer` refusé par le périphérique est journalisé (`ERROR`) et seule la cellule est sautée.
3. ~~La condition de `LitMeshRenderer.upload` (programme `surface` utilisable) est gardée~~ : corrigé par la revue (ci-dessous) : seul le `VertexArray` de la façade a besoin du programme `surface`, le buffer de l'API et donc l'ombre n'en dépendent pas.

**Cartes d'ombre, texel par texel** (sonde hors dépôt, jamais commise : `GameSceneWidget` appelle après `env.renderAhead` une classe qui lit les trois cartes, 2048², par `glGetTextureImage` en `GL_DEPTH_COMPONENT` / `UNSIGNED_INT` et les écrit en fichier, aux frames 12, 25 et 35 de la capture ; avant = dementia `0ce07898`, après = cet arbre, ege, gale, eMapRender de `~/.m2`, llvmpipe ; les trois frames donnent les mêmes comptes, 4 194 304 texels par carte) :
| scène | cascade | texels couverts | texels différents | écart max (niveaux des 24 bits) |
|---|---|---|---|---|
| `village_day` | 0 | 992 027 | 4 484 | 9 |
| `village_day` | 1 | 973 136 | 33 600 | 18 |
| `village_day` | 2 | 446 897 | **0** | |
| `range` | 0 | 317 508 | 1 810 | 5 |
| `range` | 1 | 227 132 | **0** | |
| `range` | 2 | 44 410 | **0** | |
- **Ce n'est donc pas « 0 texel » sur les six cartes, et c'est la classe attendue** (8.3, 8.7) : les triangles que le volume de la lumière découpe. Deux preuves. (a) **Position** : 100 % des texels différents (4 484, 33 600 et 1 810) sont dans une tache de texels couverts qui touche le bord de la carte (les cascades fixes recoupent les bâtiments et les arbres sur leurs côtés ; l'image de différence les montre sur les murs hauts et les houppiers du bord) ; aucun dans une tache intérieure ; les trois cartes sans tache au bord sont à 0. (b) **Ablation** : la matrice de la lumière multipliée par une échelle (copie de `ShadowMapResources.beginDepthPass` hors dépôt, des deux côtés, pour que le volume contienne tout) : `range`, échelle 0,4 en x et y : **0 texel sur les 3 cartes** ; `village_day`, 0,4 : cascades 1 et 2 à 0, cascade 0 à 14 085 ; 0,1 : cascade 0 à 201 (au centre : ce que seule l'échelle en z a retiré, le plan proche ou le plan lointain) ; **0,1 en x et y et 0,1 en z : 0 texel sur les 3 cartes** (138 008, 31 502 et 4 404 texels couverts). Sans découpage, les deux chemins sont identiques au bit, arbres et obstacles compris.
- Le biais (`DepthBias(1, 1, 0)` contre `polygonOffset(1, 1)`) n'est donc pas en cause, et la conversion après le produit (`z = (z + w) / 2`) se vérifie sur de vrais sommets de dementia, pas seulement sur ceux de `scene-check`.

**Sonde d'état** (copie de `ShadowMapResources` hors dépôt avec deux compteurs, lus autour de `GameSceneWidget.onDraw`, plus `GlStateCache.handBackCount()`) : l'état de la façade posé dans les passes d'ombre (test de profondeur, `polygonOffset(1, 1)`, programme `depthPass` hérité : `beginFacadeDraws`) **3 → 0** par frame et les dessins de lanceurs de la façade **6 → 0** (3 cascades × 2 lanceurs), sur `village_day` et sur `range` ; restitutions par frame **inchangées**, `village_day` 4 et `range` 9 (chaque passe de l'API qui se ferme en compte une, 8.8 ; `night_fog` non remesuré). Plus aucun lanceur de la façade dans les scènes mesurées : le programme `depthPass` hérité d'ege n'y est plus posé (le terrain d'eMapRender, le labo et les entités d'ege sont à l'API) ; son sort (ege, les éditeurs) n'est pas du ressort de ce lot.

**Pixels** (compte exact `REF_FUZZ=0 REF_MAX_PIXELS=0`, rien de réenregistré, deux comparaisons de suite sur l'arbre final avant le rebase, qui n'a ajouté que des tests ; ewol de `origin/develop` (`c7e4df0`) et etk (`44ba6d9`) construits dans un dépôt Maven privé, le reste de `~/.m2`) : `village_day`, `night_fog`, `range`, `range_impacts`, `night_fog_msaa` **0 px chacune**, deux fois. **`menu` : 112 574 px, avant comme après** : la référence `2c17ba79` est antérieure à `0ce07898` (« the UI takes ewol's medieval theme pack », 2026-12-06, session ewol), qui a changé les boutons du menu ; la même ligne sort de `0ce07898` sans ce lot, et l'image d'après est identique à celle d'avant, **0 px, deux fois**. Ce n'est pas un écart de R4.5b ; la référence de `menu` est à réenregistrer par qui a changé le thème.

**Temps** (corrigé par la revue ; sonde `nanoTime` autour de `GameSceneWidget.onDraw`, dessin compris, llvmpipe synchrone ; 40 frames, médiane des frames 10 à 39 ; **5 exécutions de chaque côté, entrelacées** avant / après, avant = `13fba9ab` (`8802dac3^`), après = `28d575ee` ; poste partagé) : médianes par exécution, médiane des médianes. `village_day` avant 59,5 / 59,0 / 61,2 / 59,9 / 68,8 → **59,9** ; après 59,9 / 62,1 / 60,5 / 60,9 / 58,8 → **60,5 ms**. `range` avant 82,8 / 81,9 / 81,5 / 81,6 / 82,3 → **81,9** ; après 82,5 / 92,3 / 82,2 / 81,9 / 82,6 → **82,5 ms**. **+0,6 ms sur les deux scènes, dans le bruit** (dispersion d'une même version : 58,8 à 68,8 ; 81,5 à 92,3). Le « +2 ms » de la première mesure et sa cause (« la reprise des cellules envoie deux fois ») étaient faux : `village_day` a une caméra fixe (`CaptureScene`), donc après le réchauffement aucune cellule n'est reprise ni envoyée, ni deux fois ni une. Ce que l'ombre ajoute par frame est le **coût par dessin de l'API** : **138 dessins d'arbres par frame sur `village_day` (46 cellules × 3 cascades) et 21 sur `range` (7 × 3)**, chacun un `bindVertexBuffers` et les constantes poussées, là où la façade liait un vertex array ; 0,6 ms / 138 ≈ 4 µs par dessin au plus, qui ne se distingue pas du bruit. Compteur : un `AtomicInteger` dans `TreeShadowCaster.renderShadowDepth`, hors dépôt.

**Cliquets** : `OpenGL.` **145** inchangé (`RenderMode` des deux lanceurs n'était qu'un import) ; troisième compteur **186 → 182** (`FacadeRatchetTest`, plafond exact, mesuré fichier par fichier avec les motifs du test : **−3 imports de `gale.backend3d`** (`RenderMode` dans les deux lanceurs, `VertexArray` dans `TreeShadowCaster`) et **−1 mention nette** des ressources de la façade (`TreeShadowCaster` −1, `LitMeshRenderer` −1 avec `Packed.vertexArray()`, **`ObstacleShadowCaster` +1** : il garde et lit un `ResourceVirtualArrayObject`, 4 mentions, ses buffers sont ceux du VAO). Les lanceurs ne nomment donc pas tous deux « plus aucun vertex array de la façade » : seul celui des arbres).

**Tests** : `ShadowCastersApiTest` (6 d'origine, 11 après la revue, périphérique nul : les deux lanceurs sont ceux de l'API, un dessin du maillage des obstacles dans chaque cascade et 6 indices à chaque fois, rien avant l'envoi au périphérique ni après `detach`, une cellule d'arbres dessinée depuis son buffer et seulement quand elle en a un et des triangles, le buffer refait quand les sommets changent, ancien rendu au périphérique, refait sur un autre périphérique, pas de buffer pour une cellule vide). Une mutation (`drawsThroughRenderApi()` faux) fait tomber la JVM de test (les lanceurs de la façade appellent GL sans contexte) : le test la voit. Suite complète (`lourd mvn test`, une fois, en arrière-plan, sur l'arbre d'avant le rebase, donc avant le commit de tests de l'autre session) : **3 483 tests, 7 échecs, les 7 connus** (`TreeFieldTest` ×5, `RangeMapGeneratorTest` sapin, `ProjectileCombatTest` feuillage), aucun de plus. Après le rebase sur `13fba9ab` (les tests @2 de l'autre session) : `ShadowCastersApiTest`, `FacadeRatchetTest`, `TreeFieldTest`, `ProjectileCombatTest` verts, `RangeMapGeneratorTest.theGroveTargetIsShotThroughTheFoliageOfAFir` encore rouge (à cette session).

**Revue** (2026-12-06, dementia au-dessus de `28d575ee`) : quatre commits. (1) `[FIX]` `LitMeshRenderer.upload` ne demande le programme `surface` que pour le `VertexArray` de la façade : le buffer de l'API, donc l'ombre, n'en dépend pas (écart 3 corrigé ; il rend aussi le test de changement de périphérique possible sans GL). (2) `[TEST]` quatre chemins de durée de vie sans test, sur le périphérique nul : les buffers rendus avec `LitMeshRenderer.release()`, la cellule vide qui rend son buffer, le buffer refait sur un autre périphérique par `TreeRenderer.prepare` sans cellule reprise (`FacadeMode.NONE`, atlas sans GL), `LAYOUT` égal à `VertexArray.layout(…)` des mêmes attributs (partagés dans `LitMeshRenderer.ATTRIBUTES`). Les attributs partagés, importés par `VertexArray.Attribute`, et les deux `VertexArray.create` en ligne ramènent le troisième compteur de 182 à **180** (plafond baissé dans le même commit). **Mutations** (faites hors dépôt, aucune commise) : retirer `this.lit.upload(this.drawn)` de `prepare`, retirer `giveBackBuffer()` de `release`, retirer le rendu quand la cellule est vide, changer un décalage (normale 3 → 4 flottants) ou une location (couleur 3 → 1) de `LAYOUT` : **chacune fait échouer un test**, aucune avant. (3) `[FIX]` un périphérique qui refuse le buffer (`ensureBuffer`) n'est plus redemandé à chaque frame par cellule : refus retenu par périphérique (comme `ShadowDepthDrawer.failedKeys`), une erreur journalisée, aucun nouvel essai avant un autre périphérique ; testé par un mandataire qui compte les `createBuffer`. (4) `[DOC]` le commentaire du cliquet et le texte « Cliquets » ci-dessus. Le « Temps » est refait.

**Ce que R4.5c doit savoir** :
- `LitMeshRenderer.Packed` a déjà son `GpuBuffer` (`buffer()`, `streams()`, `ensureBuffer(device)`, `giveBackBuffer()`) et sa disposition (`LitMeshRenderer.LAYOUT`, locations 0, 2 et 3 comme `surfaceNative` les lira) : la passe éclairée des arbres peut le dessiner telle quelle ; le `VertexArray` de la façade et son `sent` partent avec le dernier dessin éclairé par la façade.
- Les ombres de dementia ne passent plus par la façade : mesurer les classes de pixels de R4.5c contre **cet arbre** ; les cartes d'ombre ne bougeront plus avec R4.5c, seule leur lecture par les récepteurs ([0, 1]) change.
- **Les cartes de l'API ne sont pas identiques au bit à celles de la façade pour les triangles découpés** par le volume de la lumière (ci-dessus) : si R4.5c voit des ombres changer au bord d'une cascade, elles viennent de là et non du récepteur ; l'ablation par l'échelle de la matrice (probe hors dépôt) le sépare.
- Le menu est à 112 574 px contre sa référence depuis `0ce07898` : un filet de six scènes à 0 px n'existe qu'après le réenregistrement de `menu` (ou en comparant à l'image de la base, comme ici).

### R4.5c : toute la scène opaque de dementia par l'API (2026-12-06)

**Commits** (dementia, branche `r45c` au-dessus de `66df0be8`, deux, **locaux au moment de l'écriture, poussés par la session principale** ; compilation et tests verts à chacun) : `0de81152` `[FEAT]` le code, `0836579d` `[TEST]` le réenregistrement des références ; la revue ajoute six commits au-dessus, **poussés** (`e94a6c96`, `3cfe0cd4`, `2eafe0d9`, `22e5c4bf`, `fb37172c`, `fe1d735e`, voir « Revue »). Rien n'est changé dans gale (hors ce texte), ege, eMapRender, loader3d, les éditeurs.

**Ce qui est fait** :
- Programmes natifs `#version 450` : `surface`, `terrain`, `lampPalette`, `impostor` ; la lumière « Surface light » est un seul jeu d'includes (`surfaceLightTypes.glsl`, `surfaceLightMembers.glsl`, `surfaceLight.glsl`, `lampDraw.glsl`) et un seul écrivain Java (`SurfaceLightWriter`).
- `SurfaceView` (passe, vue, ombres ou non) : `LitMeshRenderer`, `ObstacleRenderer`, `TreeRenderer` (maillages et impostors : `ImpostorDrawer`) y dessinent, un dessin par appel, état de la façade (pas de cull, profondeur LESS avec écriture, pas de mélange). Décalques : `DepthBias(-2, -1, 0)`. Arme : `clearDepth` de sa passe. Le set 0 est celui d'ege, réécrit et relié par chaque dessinateur ; l'arme est le dernier utilisateur d'une passe.
- Terrain et modèles de lampes : la lumière est un `DrawExtras` (`ShadingExtras`, 12 noms de la lumière de surface + `in_surfaceSet`, soit 13), donné à `MapScene.setTerrainExtras` / `TerrainLights.setExtras` et à `ComponentRenderMeshPalette.setDrawExtras` (4 Uri) : pas de programme pris par son nom. Les tableaux entre étages de `lampPalette` sont aplatis ; après la revue ci-dessous, 12 emplacements de sortie (48 composantes à 4 par emplacement, `gl_Position` non compté) sous les 16 (64) que Vulkan garantit. **gale ne vérifie pas ce plafond** (ni à la création du pipeline ni au chargement du programme) : seul `ShaderResourcesTest` le garde, côté dementia.
- Supprimés, **sans repli de la façade** : `ShaderAssembler` (formes), `GlPrograms`, `ShadowGate`, `ShadowReceiver`, `ShadingUniforms` et leurs tests.
- Cliquets : `OpenGL.` **145 → 101** (estimation 113), troisième compteur **180 → 37**.

**Pixels** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, contre les références précédentes ; chaque pixel classé par ablation, un dessinateur retiré à la fois dans l'ancien et le nouveau code, et par recadrage) : **acceptés par la session principale (délégation de l'utilisatrice, 2026-12-06)**.
| scène | pixels | classes |
|---|---|---|
| `village_day` | 82 (108 niveaux au plus) | 72 obstacles, 10 arbres ; décalages d'un pixel aux silhouettes et aux contacts mur / sol, un bord toit / arbre ; 0 sans dessinateur |
| `night_fog` | 122 (44) | 13 obstacles, 17 arbres ; 92 de 1 niveau dans le terrain lointain sous le brouillard (0,14 à 0,27 % des pixels des lignes 290 à 350, 0,02 à 0,04 % plus près) ; 1 bord de terrain contre le ciel (28) |
| `menu` | 0 | |
| `range` | 3 (48) | 2 arbres, 1 obstacle, aux silhouettes ; 0 sans dessinateur |
| `range_impacts` | 4 (21) | 2 arbres, 1 paquet, 1 bord de boule de feu translucide sur le terrain (12) |
| `night_fog_msaa` | 165 (12) | 47 obstacles, 34 arbres, 84 de 1 niveau sous le brouillard |
- Aucun changement de couleur, d'objet, d'éclairage ou d'ombre. Les ombres ne bougent pas (lanceurs de R4.5b). Les scènes sans brouillard, **tous dessinateurs retirés, 0 pixel** : le terrain natif calcule comme l'ancien ; les 1 niveau du brouillard sont l'arrondi [0, 1] de la profondeur du terrain que le brouillard relit (§3.7, classe 4), croissant avec la distance. Pas d'ablation « brouillard nourri de l'ancienne profondeur » : le classement repose sur ces deux faits.

**Temps** (sonde `nanoTime` autour de `GameSceneWidget.onDraw`, 40 frames, médiane des frames 10 à 39, 5 exécutions entrelacées, llvmpipe) : `village_day` avant 55,7, après **59,1 ms (+3,4, +6 %)** ; `range` avant 79,0, après **80,7 ms (+1,7)**. Accepté par la session principale : c'est le coût par dessin de l'API sous llvmpipe, **une piste d'optimisation pour la fin de R4**.

**Restitutions par frame** (sonde hors dépôt : `GlStateCache.handBackCount()` autour de `onDraw`) : `village_day` **5** (4 avant), `night_fog` **6** (5), `range` **13** (9). Chaque écart est un passage API vers façade qui n'existait pas : l'arme (API) suivie des lueurs et éclairs (façade), et pour `range` les deux vignettes (scène par l'API, puis le recouvrement de la façade).

**Vérifications** : suite complète (`lourd mvn test`, une fois) **3 490 tests, 0 échec** ; `SurfaceDrawingTest` (périphérique nul : un dessin par appel, état dont le biais des décalques, bloc aux décalages de la réflexion, autre périphérique, objets rendus) ; `ShaderResourcesTest` réécrit pour les includes ; labo (`smoke.sh --lab`, 4 exécutions) **273 à 396 px** contre l'ancien code, pour un bruit de 234 à 235 px d'une exécution à l'autre ; `-Dgale.debug=true` avec `MESA_DEBUG=1` sur `village_day`, `night_fog` et `range` : aucune erreur GL. Les éditeurs et `eArchi` ne dépendent pas de dementia (compilation hors ligne impossible ici : le `ewol` de `~/.m2` n'a pas `Sizer`, sans lien avec ce lot).


**Revue (2026-12-06)** : six corrections dans dementia, rien dans gale ni ege (hors ce texte). Chacune laisse compilation et tests verts ; les huit scènes de référence (les six et `scope`, `underwater`) restent à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`), comparées deux fois sur l'arbre final.
- `e94a6c96` **`lampPalette` sous 16 emplacements** : le vertex shader sortait 26 emplacements (104 composantes), au-dessus des 16 (64) garantis ; gale ne le vérifie pas (le §3.4 et `RENDER_VULKAN.md` le disaient à tort). Les sorties mortes sont retirées, `fragPosLightSpace` est calculé dans le fragment shader (`in_lightSpaceMatrix[i] * vec4(io_worldPosition, 1)`) : **12 emplacements, 48 composantes**. `ShaderResourcesTest` compte emplacements x 4 contre 64 (`gl_Position` laissé de côté). 0 px sur les six scènes (le produit par pixel ne déplace aucun pixel ; il n'est pas prouvé identique au bit à l'interpolation du produit par sommet).
- `3cfe0cd4` **arbres lointains** : quand le programme des impostors est inutilisable, repli sur le maillage de LOD moyen ; test `FarTreesTest` (un périphérique qui refuse le programme).
- `2eafe0d9` **set 0 partagé** : `withView` du fusil réécrivait le bloc `ViewSet0` d'ege et `SceneDraw.bindSet0` ne réécrit plus une fois `set0Written` ; `SurfaceView.restore()` redonne le bloc de la vue principale après l'arme (dans un `finally`) ; test `SurfaceDrawingTest` sur `NullDevice` : un dessin après l'arme voit les matrices de la vue principale (avec contrôle négatif). ege n'est pas touché.
- `22e5c4bf` **paquets du combat** : ils étaient refaits à chaque frame en `GpuBuffer` STATIC neufs. `LitMeshRenderer.framePacked()` les copie une fois dans l'anneau de la frame (valide dans sa seule frame, vérifié par `Frame.index()`), tous les points de vue les dessinent ; tests de l'anneau dans `SurfaceDrawingTest` (une copie par frame, partagée par les vues).
- `fb37172c` **gaspillage par dessin** : la « Surface light » n'est écrite qu'une fois par version de `FrameShading` (`SurfaceBlock`, `needsLampsOf` pour les lampes), tables de noms statiques dans `SurfaceLightWriter`, plus de réallocation de `projectionZeroToOne`, tableaux de travail réutilisés. **Écart** : `SceneDraw.shadows()` ne peut pas être réutilisé, `end()` le remet à `none()` hors du rendu d'ege ; `SurfaceView` garde un `Shadows` partagé par frame. Test : la lumière n'est écrite qu'une fois pour plusieurs dessins.
- `fe1d735e` **nit** : `LabView.treesPacked` est envoyé au périphérique dans `prepare`, plus dans la passe.
- Ce paragraphe corrige aussi « 13 noms + `in_surfaceSet` » : `ShadingExtras` a 12 noms, 13 avec `in_surfaceSet`.

**Temps après revue** (sonde `nanoTime` autour de `GameSceneWidget.onDraw`, médiane des frames 10 à 39 de chaque exécution, 8 exécutions entrelacées avant / après, llvmpipe ; une première série de 4 donne la même conclusion) : `village_day` avant **58,4**, après **58,6 ms** ; `range` avant **83,4**, après **80,5 ms**. Le bruit d'une exécution à l'autre (57 à 75 ms, 79 à 115 ms) est plus grand que l'écart : le gain des paquets et des écritures par dessin ne se voit pas sous llvmpipe, il n'y a pas de régression. Suite complète de dementia (`lourd mvn test`, une fois) : **3 480 tests, 0 échec** ; `FacadeRatchetTest` vert aux plafonds inchangés (101, 0, 37) ; `-Dgale.debug=true` avec `MESA_DEBUG=1` sur `village_day`, `night_fog` et `range` : aucune erreur GL.

**Ce que R4.5d doit savoir** : le set 0 est partagé avec `env.render` (chaque dessinateur le réécrit) ; `SurfaceView.of(env, pass, view, shadowed)` ne dessine que si `renderAhead` a fait la carte d'ombre factice (sinon `canDraw()` est faux) ; reste à la façade : le recouvrement (lueurs, éclairs), le HUD, le peintre et le voile.

### R4.5d : les translucides et ce qui passe sur l'image par l'API (2026-12-06)

**Commits** (dementia, `develop`, poussés, au-dessus de `4382c3dd` ; compilation et tests ciblés verts à chacun) : `3e276b66` `[FEAT]` le code (lueurs, éclairs du fusil, voile ; plafonds du cliquet), `6d4940dd` `[TEST]` `OverlayDrawingTest`, `5e072350` `[DOC]` (`RULES_RENDER.md`, `GlBridge`), `b0f010a8` `[REFACTOR]` plus de `handToFacade()` avant `env.render` (0 px de plus, restitutions de R4.4), `351df63a` `[TEST]` réenregistrement de `range_impacts`. Rien n'est changé dans ege, eMapRender, gale (hors ce texte), ewol.

**Ce qui est fait** :
- **Lueurs et éclairs** : `CombatRenderer.renderOverlay` dessine par `ege.render.ShapeRenderer` dans la passe de la vue : un `fadedTriangles` par groupe de `visibleGroups` (même ordre, même alpha en constante de mélange `(0, 0, 0, alpha)`, couleur d'alpha 1 comme avant), test de profondeur `LESS` sans écriture ; les éclairs du fusil sans test, avec la projection de l'arme (`weapon`, `begin` repris après `drawViewModel`). `drawGlow` est une méthode statique (`CombatRenderer.drawGlow(shapes, glow, pass, depthTest)`, testée). Plus d'état de la façade dans `renderOverlay` (`disable(blend)`, `restoreState`, `blendColor`, `GlBridge.feed`) : `ResourceColored3DObject` (`painter`) disparaît de `CombatRenderer`.
- **Voile sous l'eau** : `UnderwaterView.draw(pass, alpha)`, un quad en espace de clip par `ShapeRenderer` (mélange `ALPHA`, ni test ni écriture de profondeur), même teinte, **même opacité à l'écran : 0,3 fixe** (le programme écrit l'alpha de chaque sommet, `alpha()` ne décide que du dessin : pas de rampe ; corrigé par la revue ci-dessous) ; les matrices identité de la pile de la façade ne sont plus écrites. Le voile des vignettes (`InsetRenderer.over`) est le même appel.
- **L'arme et la lunette** : le fusil était à l'API depuis R4.5c (`SceneView` de l'arme, `clearDepth`) ; R4.5d n'y touche pas, seuls ses éclairs changent de dessinateur. `ScopeOverlay` est un dessin du HUD (ewol) : hors lot, il reste jusqu'à R4.2.
- **`over` n'est plus à la façade** : ni dans la vue principale ni dans les vignettes ; les repères (`drawGuides`) restent à la façade (R4.5e) et demandent eux-mêmes `handToFacade()` + l'état (test de profondeur, mélange) quand les repères sont allumés.
- **Pas de `handToFacade()` avant `env.render`** (`b0f010a8`, écart avec le texte, qui garde le geste implicite dans le §3.1 sans le dire) : les dessinateurs de dementia entre le ciel et le voile (le jeu, les obstacles, le combat, le recouvrement) ne passent plus par la façade, et la passe reste celle de l'API ; le retirer est sans effet sur les 8 scènes (0 px de plus) et ramène les restitutions à leurs valeurs d'avant R4.5c. **Faux, corrigé par la revue** : « rien … ne passe plus par la façade » ne valait pas pour ce que `env.render` dessine : les repli de la façade d'ege (`ComponentRenderMeshPalette.renderThroughFacade`, les lampes avant l'envoi de leur palette ou de leur maillage ; les autres `ComponentRender*` ; `EngineSkybox.renderThroughFacade`) dessinent encore par la façade, avec le test de profondeur que l'appelant a laissé (voir la revue).
- **Cliquets** : `OpenGL.` **101 → 76 → 74** (estimation 82), puis **75** après la revue ; compteur caché **37 → 28** ; `GlInterop.` 0. Il reste 75 : `GameSceneWidget` (état d'ewol autour de la frame), `InsetRenderer` (viewport, scissor, repères), `LabView`, `LabPainter`, `GlBridge`.

**Pixels** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, contre les références de R4.5c ; deux comparaisons sur l'arbre avant le réenregistrement, mêmes comptes, `range_impacts.png` identique d'une exécution à l'autre) : **7 scènes à 0 px**, dont `scope` et `underwater` (qui gardaient ce lot : l'arme sous la lunette et le voile à 0,3) ; `range_impacts` **9 px** (53 niveaux au plus), **acceptés par la session principale (décision D10, délégation de l'utilisatrice, 2026-12-06)** : `range_impacts` est réenregistré seul (`351df63a`), les huit scènes comparées deux fois ensuite : **toutes à 0 px**.
| scène | pixels | classe |
|---|---|---|
| `village_day`, `night_fog`, `menu`, `range`, `night_fog_msaa`, `scope`, `underwater` | 0 | |
| `range_impacts` | 9 | bord de la boule de feu translucide sur le terrain : 9 pixels isolés le long du contact sphère / sol (x 123 à 510, y 205 à 308), tous plus clairs (le translucide gagne le test de profondeur là où le terrain le gagnait, ex. 149,204,81 → 192,217,131) ; classe « contact », arrondi [0, 1] de la profondeur du terrain contre celle de la sphère (§3.7), la même que « 1 bord de boule de feu translucide (12) » de R4.5c. **Pas d'ablation faite** (classement par la position et par le fait que les lueurs testées sont les seules à lire la profondeur) |
Recadrages : `scratchpad/r45d/crops/range_impacts-montage.png` (référence, nouveau, différence x 8, 6 fois) et `diff-range_impacts.png`, dans le clone gardé de la session. **Équité** : aucun alpha, aucune constante, aucun facteur de mélange ne change (états égaux au facteur près, `OverlayDrawingTest`) ; le voile est inchangé en force (0,3 à l'écran avant comme après, sous le plafond de 0,45 : voir la revue) et sa scène à 0 px ; les 9 pixels montrent un peu **plus** de l'effet translucide à un contact avec le sol, jamais une couverture d'un combattant (aucun combattant dans ces pixels), et l'opacité d'une lueur ne change pas. Seule `range_impacts` est réenregistrée (les sept autres références sont celles de R4.5c, intactes) ; la session principale a jugé les 9 pixels invisibles, isolés dans la lueur de la boule de feu, sans combattant.

**Temps** (sonde `nanoTime` autour de `GameSceneWidget.onDraw`, médiane des frames 10 à 39 de chaque exécution, 4 exécutions entrelacées avant / après, llvmpipe, **poste chargé par d'autres sessions**, bruit de 57 à 73 ms et de 81 à 143 ms) : `village_day` avant **64,4**, après **65,5 ms** ; `range` avant **99,9**, après **99,7 ms** : pas d'écart mesurable.

**Restitutions par frame** (sonde `GlStateCache.handBackCount()` autour de `onDraw`) : `village_day` **5 → 4**, `night_fog` **6 → 5**, `range` **13 → 9** (les valeurs d'avant R4.5c). Avec le seul `3e276b66` elles restent à 5 (`village_day`) et 12 (`range`), mesurées : la restitution des lueurs derrière l'arme est remplacée par celle de la fermeture de la passe (l'appel de la façade qui suit, `disable(flag_depthTest)` avant le HUD, voit l'API avoir écrit en dernier) ; c'est le retrait de `handToFacade()` après le ciel (`b0f010a8`) qui l'enlève. Ce qui reste, jusqu'à R4.2 : les cascades d'ombre (3 : `renderAhead` fait monter la sonde de 3), la fermeture de la vue suivie de l'état d'ewol (1), et pour `night_fog` et `range` les passes du brouillard et des vignettes.

**Vérifications** : suite complète de dementia (`lourd mvn test`, une fois) **3 492 tests**, 1 erreur : `ShowcaseTest.theLabelsLie…` « Disk quota exceeded » (le disque temporaire du poste, des écritures d'une autre session) ; seul, `ShowcaseTest` 9 / 9 verts. Le compte monte de 12 sur les 3 480 de R4.5c : 5 sont ceux d'`OverlayDrawingTest`, les autres viennent de ce qui a été poussé dans dementia depuis (non détaillé). `-Dgale.debug=true` avec `MESA_DEBUG=1` sur `village_day`, `night_fog`, `range`, `range_impacts` et `underwater` : aucune erreur GL au journal ; le mode debug est bien allumé (`Picked up JAVA_TOOL_OPTIONS: -Dgale.debug=true` à la première ligne du journal du jeu, et `DebugSetting.enabled()` rend `true` avec la même propriété ; gale n'écrit pas de ligne propre au mode). Tests ciblés : `OverlayDrawingTest` (5 : un dessin par groupe et sa constante dans l'ordre, test sans écriture, éclairs sans test, pas de passe : lot vidé sans dessin, voile en un quad `ALPHA` sans profondeur, voile seulement s'il y a de l'alpha), `FacadeRatchetTest`, `SurfaceDrawingTest`, `UnderwaterViewTest`, `CombatRenderer*Test`.

**Revue (2026-12-06)** : trois corrections dans dementia (`GlBridge`, `UnderwaterView`, `CombatRenderer`, `Dementia`), une dans ege, des tests, pas de pixel : les huit scènes de référence restent à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`), comparées deux fois sur l'arbre final.
- **Test de profondeur avant `env.render`** : `b0f010a8` avait retiré `OpenGL.enable(flag_depthTest)` avec `handToFacade()`. Les repli de la façade d'ege dans `env.render` (cités plus haut) dessinent avec le test que leur appelant a laissé : dans les premières frames d'une partie chargée, une lampe pouvait se voir à travers les murs. `GlBridge.renderEnvironment` (un seul appel, la vue principale et les vignettes) redemande le drapeau avant `env.render` et rien d'autre : la passe reste celle de l'API, `handToFacade()` reste retiré. Test `GlBridgeTest` (un moteur d'essai lit le drapeau quand il est dessiné ; contrôle sans le pont). Cliquet `OpenGL.` **76** (le même nombre d'usages qu'avant `b0f010a8`), puis **75** : le `enable(flag_depthTest)` des repères des vignettes (`InsetRenderer.over`) était annulé par le `disable` de `drawGuides` avant son premier dessin, retiré. Les restitutions par frame ne sont pas remesurées (le drapeau est différé : l'appel n'en fait pas lui-même).
- **Opacité du voile (D12)** : fixe, **0,3**, quoi que dise `alpha()` : `shapeNative.vert` écrit `io_color.a = 0.3` (le `simple3D.vert` de la façade faisait de même : ce n'est pas né de R4.5d) et le mélange `ALPHA` lit cet alpha. `alpha()` (rampe de 0,3 m, `MIN_ALPHA` 0,28, jusqu'à `MAX_ALPHA` 0,45 à 5 m) ne décide que du dessin. Rien n'est changé du comportement ; les affirmations fausses (« même opacité (rampe, `MIN_ALPHA`, plafond 0,45) » plus haut, la doc de `UnderwaterView`, les commentaires d'`OverlayDrawingTest`, `RULES_RENDER.md`, le `CLAUDE.md` de dementia) sont corrigées, et `OverlayDrawingTest.theVeilIsAFixedOpacityWhateverTheDepthAndNeverOverTheCap` fixe l'état : le même quad dans le même état à toute profondeur, 0,3 lu dans le programme, sous le plafond de 0,45. **Question ouverte pour l'utilisatrice : rampe jusqu'à 0,45 ou opacité fixe 0,3 ?** (la rampe changerait le jeu : un voile plus dense en profondeur, jusqu'à 0,45 ; non fait). **Réponse (2026-12-07) : « un voile qui monte progressivement jusqu'au plafond de 0,45 »** : fait, `UnderwaterView.draw` dessine le quad en `CONSTANT_ALPHA` avec `min(0,45, alpha())` (`fadedTriangles`, comme les lueurs), la voie des vignettes (`InsetRenderer.over`) et celle de la vue principale passent par `UnderwaterView.alphaAt` ; la rampe garde sa courbe (0,29 à 0,3 m, 0,31 à 1 m, 0,38 à 3 m, 0,45 à 5 m). Seule `underwater` change : sa caméra est à 0,3 m, le voile passe de 0,3 à 0,29 (`REF_FUZZ=0 REF_MAX_PIXELS=0` : 514 741 px sur 518 400, 3 niveaux au plus ; les sept autres à 0 px) ; elle est réenregistrée seule dans un commit à part (dementia `[TEST]`, sur la décision de l'utilisateur), les huit scènes comparées ensuite deux fois : toutes à 0 px. `OverlayDrawingTest.theVeilIsAFixedOpacity…` est remplacé par quatre tests (le quad en `CONSTANT_ALPHA`, l'opacité suit la rampe, jamais au-dessus de 0,45, vignettes = vue principale).
- **Équité : pas de démarrage sans `shapeNative` (D13)** : un ege construit `-Dexec.skip=true` n'a pas le programme des formes, et `ShapeRenderer` n'a aucun repli : après un avertissement, plus de lueur, de faisceau translucide ni de voile, et un projectile qui n'est qu'un faisceau devenait invisible. `RequiredPrograms` (appelé par `Dementia.main` après `Ege.init()`, avant la fenêtre) vérifie les sorties `.spv` des deux étages et arrête le jeu, statut 2, avec un message qui nomme la cause et la reconstruction (`glslc`, `spirv-cross`, `mvn install -pl ege` sans `-Dexec.skip=true`). Le booléen de `fadedTriangles` est aussi lu au site d'appel (`CombatRenderer.drawGlow` le rend, `UnderwaterView.draw` le lit) : la perte est journalisée une fois, en `ERROR`. Tests : `RequiredProgramsTest` (le build de cet arbre, les deux étages manquants, un seul), `OverlayDrawingTest` (un périphérique sans le programme des formes : `drawGlow` rend `false`, une erreur pour trois frames ; le voile de même). Ce que `-Dexec.skip=true` fait de dementia est écrit dans son `CLAUDE.md` (section Build) : le jeu refuse de démarrer ; les ombres du terrain, des arbres et des obstacles manquent aussi (pas de `depthPassNative`).
- **Tests de `renderOverlay`** : `RenderOverlayTest` (périphérique nul, un tir à la première personne) : l'ordre lueurs (testées, non écrites), fusil (éclairé, écrit), éclairs (ni testés ni écrits), et le bloc Draw d'une lueur porte la projection de la vue, celui d'un éclair la projection de l'arme (comparés au bloc d'un dessin de `ShapeRenderer` fait à part, avec un contrôle que les deux blocs diffèrent). `OverlayDrawingTest` libère le voile de son dernier test.
- **ege** : `ShapeRenderer.begin` convertit la projection (`ClipSpace.zeroToOne`) une fois, et le premier dessin après lui écrit le bloc Draw (projection, vue) ; les suivants le trouvent écrit, au lieu de les refaire pour chaque groupe (la clé de pipeline, elle, dépend du groupe). Test `ShapeRendererTest.theProjectionIsConvertedAndWrittenOncePerBeginAndFollowsEachBegin`. `tools/scene-check.sh compare` : 4 scènes à 0 px sous GL (programmes hérités, puis natifs) et sous `--backend vulkan` (lavapipe) dans les tolérances.
- **Vérifications de la revue** : suite complète de dementia (`lourd mvn test`, une fois, sur gale et ewol d'origin au moment du lot U18) **3 514 tests, 0 échec** ; suite d'ege **335** tests verts ; huit scènes de référence à **0 px**, comparées deux fois ; `FacadeRatchetTest` aux plafonds exacts (`OpenGL.` 75, caché 28, `GlInterop.` 0) ; démarrage avec un jar d'ege privé de `shapeNative.*.spv` : statut 2 et le message, sans fenêtre.
- **Commits de la revue** : dementia `28e29d82` `[FIX]` test de profondeur, `ba9e819a` `[REFACTOR]` repères, `6782b613` `[FIX]` voile à 0,3, `61bad31b` `[FIX]` refus sans `shapeNative`, `f71f12b1` `[TEST]` `renderOverlay` ; ege `f5c671d` `[REFACTOR]` `ShapeRenderer.begin`.
- **Hachages** : le §9 citait `47722f80` et `61559d89`, qui n'existent pas dans l'historique de dementia (commits locaux d'avant le rebasage) ; ce sont `b0f010a8` et `3e276b66`. Les cinq autres (`3e276b66`, `6d4940dd`, `5e072350`, `b0f010a8`, `351df63a`) existent et sont à leur place.

**Ce que R4.5e doit savoir** : il ne reste de la vue à la façade que les repères des vignettes (`InsetRenderer.drawGuides`, qui demande `handToFacade()` lui-même), l'état d'ewol autour des vignettes et le labo (`LabView`, `LabPainter`) ; `GlBridge.feed` n'est plus appelé que pour ces dessins et l'état d'ewol.

### R4.5e : les repères des vignettes et le labo de carte par l'API (2026-12-07)

**Commits** (dementia, au-dessus de `3e6e2419`) : `7aa28d73` `[FEAT]` les repères des vignettes, **poussé** (8 scènes à 0 px) ; `473f26d1` `[FEAT]` le dessin translucide du labo de carte, **poussé** aussi (il change des pixels, voir ci-dessous). Rien n'est changé dans gale (hors ce texte), ege, eMapRender, ewol.

**Ce qui est fait** :
- **Repères des vignettes** (`InsetRenderer.drawGuides`, `drawGuideGroups:490`) : `ShapeRenderer.fadedTriangles` par couleur dans la passe de la vue, `GUIDE_ALPHA` (0,55) en constante de mélange, sans test ni écriture de profondeur ; plus de `handToFacade()`, de `GlBridge.feed`, de mélange ni de constante de la façade, plus de `ResourceColored3DObject`. Le recouvrement, le voile et les repères sont tous dans la passe.
- **Profondeur d'une vignette** : effacée par sa passe à la fin de `over` (`InsetRenderer.closeView`, `PassClear.depth`), plus par `OpenGL.clear` après la fermeture. **Revue** : le premier jet effaçait `pass.viewport()`, or gale (`PassRules.checkInArea`) refuse un rectangle d'effacement hors de la zone de la passe, qui est le scissor coupé au framebuffer, pas le viewport : un widget plus grand que le framebuffer aurait fait lever une `IllegalArgumentException` à chaque image à une vignette de bord. L'effacement prend le viewport coupé par le scissor (`PassClear.clearArea`), ici et pour l'arme à la première personne (`CombatRenderer.drawViewModel`) ; rien ne se dessine ni ne s'efface quand il ne reste aucun pixel.
- **Rectangle de la fenêtre** : `InsetRenderer.Scene.window` (le rectangle de la vue principale dans la fenêtre, `GameSceneWidget.drawInsets`), au lieu de `OpenGL.getViewport()` : les vignettes se placent sans la façade.
- **Façade derrière `GlBridge.usable()`** (`InsetRenderer.render:191`, `drawPane`, `enterRectangle:415` ; `LabView:368`) : ne reste que l'état qu'ewol attend (caméra et projection, viewport, scissor et test de profondeur) et ce que la passe lit sous GL (viewport et scissor posés sur la façade, `clearFacadeView` d'une vue sans brouillard). Plus de sauvegarde du mélange ni de sa constante (rien de la vue ne les change plus). **Revue** : la couleur d'effacement, elle, est encore changée : `ViewPass.clearFacadeView(this.sky)` la pose et ne la restitue pas. C'est sans effet : la `Window` d'ewol la repose à chaque image. La baisse du cliquet comptée pour cet effacement est le même effacement déplacé derrière un appel d'ege, pas un effacement supprimé.
- **Hypothèse connue** : à la sortie, `Scene.window` remet le viewport au rectangle de la fenêtre, non à celui trouvé à l'entrée. Cela suppose que le widget du jeu remplit la fenêtre depuis l'origine (`GameSceneWidget.drawInsets` en donne le rectangle) ; un widget qui n'en occuperait qu'une partie devrait donner le viewport d'entrée.
- **Labo de carte** : `LabPainter.drawTranslucent(pass, vue, lot)` (`:37`) par `ShapeRenderer`, `CONSTANT_ALPHA` de l'alpha de chaque couleur, test sans écriture ; `LabView` appelle `GlBridge.renderEnvironment` (le test de profondeur des repli d'ege) et ne passe plus la vue à la façade ni ne nourrit sa pile.
- **Cliquets** : `OpenGL.` **75 → 51** (repères) **→ 43** (labo) ; caché **28 → 25 → 20** ; `GlInterop.` 0. L'estimation de §3.6 (≈ 25) ne tient pas : il reste `InsetRenderer` 18, `GameSceneWidget` 11, `LabView` 10, `GlBridge` 4. Le surplus est la sauvegarde et la restitution de l'état d'ewol, qui ne partent qu'avec R4.2.

**Pixels** (compte exact, `REF_FUZZ=0 REF_MAX_PIXELS=0`) : les **8 scènes à 0 px, deux fois** sur l'arbre final (et deux fois sur celui d'avant, 0 aussi) ; `range` et `range_impacts` couvrent les repères (ligne de visée, anneaux). Labo d'armes (6 captures, `smoke.sh --lab=weapon`, avant / après, deux fois chacun) : **0 px**, 6 fois sur 6 (c'est un `Lab` d'ege, ce lot ne le touche pas). **Labo de carte** (`smoke.sh --lab`, avant contre avant 266 à 287, après contre après 397 à 414 : l'heure murale « Read at » de la boîte d'info, `38 × 17` à `(954, 320)`, seul écart d'une exécution à l'autre) :

| capture | avant / après |
|---|---|
| `building`, `roofless` (sans repères) | 249 à 410 : l'heure murale seule, **0 px** hors de la boîte |
| repères allumés (`h`) | **4 312** px (4 064 hors de l'heure), 188 niveaux au plus |
| proxies des arbres (`m`) | **2 055** px (1 807 hors de l'heure), 119 niveaux au plus (hors heure) |
| personnage, aura, livre | bruit d'animation (avant contre avant 10 à 1 944 px, après contre après 1 015 à 8 053) : pas de conclusion |

Classe **faces confondues** (§3.7) : les volumes d'aide qui coïncident avec les surfaces du bâtiment (vitres des fenêtres, avant-toits, hauteur libre) gagnent ou perdent le test de profondeur dans l'autre sens, par l'arrondi [0, 1] ; tous les pixels sont dans le masque des repères (écart de l'image avec et sans repères), aucun repère perdu, 25 gagnés, les autres changent de couleur (deux volumes qui se recouvrent). **Ablation** : sans test de profondeur des deux côtés (l'ancien : test coupé et masque d'écriture coupé, le nouveau : `depthTest` faux), les captures sont **identiques au pixel** (535 px, l'heure seule, comme la capture sans repères). Le mélange (constante, couleur) n'est donc pas en cause. Hors partie : le labo n'est pas un combat, aucune règle d'équité n'est touchée ; il n'y a pas de référence du labo de carte à réenregistrer ; **accepté par l'utilisatrice le 2026-12-07** (dementia `473f26d1` poussé).

**Temps** (sonde `nanoTime` autour de `GameSceneWidget.onDraw`, médiane des frames 10 à 39, `range`, 4 exécutions entrelacées avant / après, llvmpipe) : avant **78,2 / 78,6 / 79,3 / 133,8** (médiane **79,0 ms**), après **78,8 / 79,7 / 79,7 / 92,3** (médiane **79,7 ms**) : pas d'écart mesurable (le 133,8 est une exécution perturbée).

**Restitutions par frame** (`GlStateCache.handBackCount()` autour de `onDraw`) : `village_day` **4**, `night_fog` **5**, `range` **9**, inchangées.

**Vérifications** : suite complète de dementia (`lourd mvn test`, une fois) **3 529 tests, 0 échec** ; `FacadeRatchetTest` aux plafonds exacts (43, 0, 20 ; 51 et 25 au commit des repères) ; `-Dgale.debug=true` avec `MESA_DEBUG=1` sur `village_day`, `night_fog`, `range`, `range_impacts`, `underwater` : 0 px, aucune erreur GL. Tests ajoutés : `InsetGuideDrawingTest` (2 : un dessin par couleur, la constante `GUIDE_ALPHA` dans l'ordre, ni test ni écriture, lot vidé, pas de passe : rien), `LabPainterTest` (2 : un dessin par couleur et sa constante, test sans écriture, lot gardé, rien sans passe ni après `release`) ; `PassLog` (test) est la sonde des passes de tous les tests de dessin (`OverlayDrawingTest` et `RenderOverlayTest` l'utilisent aussi, plus de copie du proxy) ; elle note maintenant le rectangle de chaque `clearDepth`. **Revue** : `InsetGuideDrawingTest` vérifie aussi l'ordre voile, repères, effacement, le rectangle effacé (celui de la vue, pas la fenêtre) et une vignette qui déborde le framebuffer (rien ne lève). Vignettes sans brouillard (`smoke.sh --mode=training`, F2) : vérifiées à l'œil avant / après (la capture n'est pas déterministe au pixel).

**Ce que R4.5f doit savoir** : `InsetRenderer` n'a plus besoin de la façade pour se placer ni pour dessiner (`Scene.window`) ; les trois fichiers qui gardent `OpenGL.` sont l'état d'ewol et ce que lit la passe sous GL. Le banc 3D peut y mettre les vignettes.

### R4.5f : le banc 3D de dementia sans ewol, sous GL et sous Vulkan (2026-12-07)

**Commits** (dementia, au-dessus de `8a77ed41`, poussés) : `95e1c1ea` `[REFACTOR]` la frame 3D sort de `GameSceneWidget` pour `SceneFrame` (8 scènes à 0 px) ; `78aca52b` `[TEST]` le banc (`SceneBenchApplication`, `SceneBenchRun`, `ValidationLog`, `tools/scene-bench.sh`, tolérances, `CLAUDE.md`) ; `2f4e2e85` `[TEST]` les 5 références GL du banc. **Revue (2026-12-07)**, dementia `4c206991` (le viewmodel tenu à 1 niveau, deux régions d'un pixel pour ses points aberrants, histogramme de la région `shaded`, reste de `night_fog_msaa` à 0), `b0c31e12` (plantages hors du dépôt : `-XX:ErrorFile`, pas de core ; ligne `SKIPPED:` et état 3), `29eb1dd7` (l'API de débogage lancée après l'attache de la boucle), `e3ba596f` et `01a83ea7` (commentaires). Rien n'est changé dans gale (hors ce texte), ege, eMapRender, ewol.

**La frame hors du widget** : `SceneFrame` (`scene/SceneFrame.java`, 548 lignes) possède l'`Environement`, la caméra, les deux projections, les réglages d'affichage, les dessinateurs (combat, obstacles, brouillard, ciel, sous l'eau), la cible de la scène, les vignettes (`InsetViews`, `InsetRenderer`), l'éclairage, le lanceur d'ombre du soleil et le cycle du jour. `SceneFrame.draw:346` (`prepare:416`, `renderAhead`, la pile par `GlBridge`, la passe de la vue avec ou sans brouillard, ciel, `renderEnvironment`, obstacles, `renderWorld`, `renderAfter`, `over:462`) rend un `Drawn` (brouillard, rectangle de la fenêtre) ; `drawInsets:492` dessine les vignettes. `GameSceneWidget` (435 lignes, avant 849) garde le HUD, les évènements, les réglages en attente et l'état d'ewol : `onDraw:266` appelle `this.frame.draw(current, getSize(), GameSceneWidget::ewolViewport)` (le rectangle d'ewol en `PixelRect` de gale, `:291`), puis le HUD, puis `drawInsets`. `GameScene.buildMatch:283` construit la partie sur une `SceneFrame` (`Match(world, loop, observed, startDebugApi)`) ; `build` l'enveloppe pour le widget, puis lance l'API de débogage (`match.startDebugApi()`) une fois la boucle attachée et l'écouteur abonné, comme avant le lot (le banc la lance tout de suite, sans widget). `GlBridge` prend `pushStack`, `popStack` et `setViewport(Vector2f)` : `SceneFrame` n'importe pas `OpenGL` (compteur caché 20, inchangé). `MatchResources` et `GameOptions.setCurrent` deviennent publics pour le banc. Une règle apprise : les vignettes ne se règlent (`insets().setMode`) qu'une fois autorisées (`setAllowed(InsetViews.allowedIn(mode))`), le widget le faisait dans `attach()`, appelé par le constructeur de `GameScene` (avant le mode d'entraînement, réglé après) ; `buildMatch` le fait avant le mode d'entraînement.

**Le banc** : `SceneBenchApplication` (`src/test/.../scenebench`, une `GaleApplication` de 960 × 540, lancée par `SceneBenchRun` à travers `Gale.run`, `onCreate:76` monte la carte comme `GameScene` et `onDraw:113` appelle `frame.draw` et `frame.drawInsets` sans HUD ni menu, puis `captureWindow`) ; scènes de `CaptureScene` : `village_day night_fog night_fog_msaa range range_impacts`. `ValidationLog` est celui d'ege (reprise).
- `lourd -c tools/scene-bench.sh record [SCENE...]` : chaque scène dessinée **deux fois**, deux images **égales au pixel** exigées, puis écrite dans `tools/scene-bench/` (committé).
- `lourd -c tools/scene-bench.sh compare [SCENE...]` : GL, Xvfb à soi (`-displayfd`), Mesa llvmpipe (la ligne `GL_RENDERER` est vérifiée), dossier utilisateur vide, audio muet, ni bus ni méthode de saisie (`DBUS_SESSION_BUS_ADDRESS` vers rien, `XDG_RUNTIME_DIR` à soi) : 0 px par défaut.
- `lourd -c tools/scene-bench.sh compare --backend vulkan [SCENE...]` : `-Dgale.backend=vulkan -Dgale.window=headless -Dgale.vk.device=cpu -Dgale.vk.windowSamples=1 -Dgale.vk.pipelineCache=off`, **lavapipe seul** (`VK_DRIVER_FILES`, couches implicites coupées, ni `DISPLAY` ni `GALE_VK_ALLOW_GPU` ; une scène sans la ligne `VK_DEVICE=...llvmpipe` échoue). Chaque scène est dessinée trois fois : debug vrai (validation et **validation de synchronisation**, `VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true`, **0 message** de l'instance à sa destruction exigé), debug faux, debug faux encore ; les trois images égales au pixel ; la première comparée à la référence GL par région.
- `tools/scene-bench.sh selftest` : le compte de pixels sur des images synthétiques (45 vérifications).
- **État de sortie** : 0 si tout a passé (ou été enregistré), 1 sinon, 2 pour un mauvais usage ou un outil manquant, **3 quand tout ce qui a tourné a passé mais qu'une scène nommée sur la ligne de commande a été ignorée** (`night_fog_msaa` sous Vulkan : la vérification n'a pas eu lieu). **Retiré le 2026-12-08** : plus aucune scène n'est ignorée (contournement de `selectCascade`, ci-dessous), l'état 3 et la ligne `SKIPPED:` n'existent plus. Un plantage du JVM écrit son rapport dans `OUTDIR/hs_err_ÉTIQUETTE-SCÈNE.log` (`-XX:ErrorFile`), sans fichier core (`-XX:-CreateCoredumpOnCrash`) : plus rien dans le dépôt ni dans `/var/lib/systemd/coredump`.

**Tolérances Vulkan contre GL** (mesurées, écrites dans le script avec leur cause, même structure que `scene-check` : régions `NOM|rect|x0,y0,x1,y1|PIXELS|NIVEAUX[|N2,N3,N6]` (le dernier champ, facultatif : un histogramme de la région, au plus N2 pixels à 2 niveaux ou plus, N3 à 3 ou plus, N6 à 6 ou plus), reste `N1 N2 N3 N6 N11`, 10 % de marge sur le tas à 1 niveau, aucune sur les pixels à 2 niveaux ou plus) :

| scène | pixels à ≥ 1 niveau | régions (pixels mesurés / permis, niveaux) | reste (≥ 1, 2, 3, 6, 11) |
|---|---|---|---|
| `village_day` | 95 | `edge` : une arête horizontale d'obstacle, la rangée y = 354 une rangée à côté : 28 / 40, 28 | 74, 48, 48, 46, 35 |
| `night_fog` | 102 | aucune | 112, 12, 12, 12, 9 |
| `range` | 732 | `shaded` : un dégradé doux (361 pixels : 210 à 1 niveau, 87 à 2, 63 de 3 à 5, 1 à 6), 361 / 380, 6 niveaux, histogramme au plus 155 à ≥ 2, 64 à ≥ 3, 1 à ≥ 6 (mesuré 151, 64, 1) ; cause non isolée (voir l'expérience A ci-dessous) | 408, 12, 9, 1, 1 |
| `range_impacts` | 4 239 | `edge` : le trait d'un impact, 94 / 100, 3 ; `outlier_a` : le pixel d'arête (603, 457), 1 / 1, 120 ; `outlier_b` : le pixel d'arête (699, 498), 1 / 1, 13 ; `viewmodel` : l'arme à la première personne, couleurs claires, canal bleu à un niveau de moins dans 3 897 pixels sur 3 899 (arrondi du mélange, hypothèse non isolée), 3 897 / 4 200, **1 niveau** (un pixel à 2 niveaux ou plus fait échouer : une régression de l'ombrage de l'arme ne passe plus) | 270, 25, 23, 22, 15 |
| `night_fog_msaa` | — | dessinée sous Vulkan depuis le contournement du 2026-12-08, aucune région | `265 67 44 17 2` (241 mesurés au niveau 1, 10 % de marge comme les autres) |

Hors régions, les pixels à 2 niveaux ou plus ressemblent (sur les échantillons regardés) à des pixels d'arête que les deux rastériseurs rangent d'un côté ou de l'autre (jusqu'à 83 niveaux là où deux surfaces se touchent), 1 ou 2 pixels par arête, jamais une surface ; aucune ligne ne manque (il y aurait des milliers de pixels).

**Expérience A (2026-12-07) : le filtrage linéaire de la comparaison d'ombre n'est pas la cause du dégradé `shaded`.** Changement temporaire, jamais commité : les cartes d'ombre lues en `NEAREST` (`min` et `mag`) dans `VkRenderDevice.createSampler` **et** dans `GlDevice.samplerParameters` (la référence GL de `range` réenregistrée à part dans cet état), puis Vulkan contre elle. Résultat : `shaded` **360 pixels** (361 avant), reste 367 (371), mêmes niveaux. (Seul Vulkan en `NEAREST` contre la référence GL linéaire : `shaded` 435, reste 1 268, tout empire, ce qui montre seulement que les deux backends lisent bien la carte comme il faut.) La cause du dégradé **reste inexpliquée** : l'ombre elle-même, une texture, l'arrondi du mélange des couleurs.

**Résultats** :
- **GL** : 5 scènes enregistrées, deux dessins égaux chacune ; **deux `compare` à 0 px** (5 sur 5, deux fois).
- **Vulkan** : 4 scènes sur 5 dans les tolérances, **0 message de validation** (synchronisation comprise) avec debug, et les trois images égales au pixel (debug / sans / encore) ; **deux exécutions du script**, images identiques d'une exécution à l'autre (`cmp`). Dessin : environ 5 s par scène sous GL, 10 s sous Vulkan (lavapipe, 3 dessins).
- **`night_fog_msaa` sous Vulkan : le JVM meurt** (SIGSEGV, adresse 8, dans le code JIT des shaders de fragment, un fil de travail de `libvulkan_lvp`, Mesa 26.3.1, aucun message de validation avant, debug ou non, `LP_NUM_THREADS` 0, 1 ou 4 pareil). Bissecté (une scène, passes coupées une à une, shaders réduits) : **seuls les shaders des formes éclairées (`surface.frag`) plantent, et seulement quand le pipeline est à 4 échantillons ET lit une vraie carte d'ombre** : la même scène avec la vue sans ombres (cartes factices 1 × 1), `night_fog` à 1 échantillon, le terrain et le ciel de la même scène à 4 échantillons dessinent sans erreur ; lire `in_cascadeCount` seul passe, un seul `textureLod(in_shadowMap[0], ...)` plante. Ce n'est ni le `switch`, ni le PCF, ni la taille de la carte. Aucune scène d'ege n'échantillonne une ombre à 4 échantillons (`scene-check` : `materials skybox postprocess debug`), le défaut n'était donc pas vu. **Non résolu, laissé à Mesa ou à une enquête plus tard** : la scène est ignorée sous Vulkan par le script (`SKIP`, puis `SKIPPED:` à la fin, état 3 quand elle est nommée sur la ligne de commande, 0 dans le tir de toutes ; `BENCH_VK_ALL=1` pour la tenter), sa référence GL est enregistrée. Un vrai GPU n'a pas été essayé (règle : lavapipe seul). **À reprendre** avec une version plus récente de Mesa, ou un équivalent sur un GPU avec l'accord de l'utilisatrice.
- **Expérience B (2026-12-07), Mesa 26.3.1, LLVM 23.1.5, lavapipe seul : le plantage n'est pas un défaut de génération de code vectoriel ni d'optimisation de LLVM.** Toujours le SIGSEGV (code JIT, adresse 8) avec : `LP_NATIVE_VECTOR_WIDTH=128` (donc pas le code 256 bits), `GALLIVM_PERF=nopt` (aucune passe d'optimisation de LLVM), `LP_PERF=no_earlyz`, `no_tex` et `no_blend` ; avec, dans dementia, le culling des faces arrière (`CullMode.BACK` au lieu de `NONE`) et un test de profondeur qui n'écrit pas (`LEQUAL_READ`). **Seul `LP_PERF=no_depth` (aucun test de profondeur dans le shader de fragment) supprime le plantage** (la scène se dessine alors, sans profondeur, donc fausse : rien à mesurer). Le défaut est donc dans la variante JIT d'un shader de fragment qui échantillonne une carte de profondeur avec comparaison **et** teste la profondeur d'une cible à 4 échantillons. Échanger les shaders de fragment des pipelines des obstacles et du terrain n'a pas été possible tel quel (les interfaces de `surface.frag` et de `terrain.frag` diffèrent : la construction des shaders échoue), et le terrain, qui échantillonne la même carte avec le même code à 4 échantillons, ne plante pas : ce n'est pas le code GLSL de l'échantillonnage seul. Dépôt Mesa non déposé. Pour un rapport en amont, ce qu'on sait : Vulkan 1.3, lavapipe, une cible couleur + profondeur à 4 échantillons, un pipeline à test de profondeur `LESS`, un shader de fragment qui fait `textureLod` d'un `sampler2DShadow[12]` (un `switch` à indice constant, un échantillonneur à comparaison) sur une vraie carte de profondeur ; un seul `textureLod` suffit. Un réducteur autonome (un programme C de quelques dizaines de lignes avec ce pipeline) reste à écrire.
- **Cause trouvée (2026-12-08) : un défaut du JIT de lavapipe (Mesa 26.3.1, LLVM 23.1.5), pas de notre code ; un vrai GPU n'est pas concerné.** Le code JIT désassemblé au point de la faute (le `hs_err`, puis le jeu sous gdb, la pile et le bloc `View` relus) : l'instruction fautive est la vérification de bornes d'une lecture du bloc uniforme `View` (`cmp idx, 8(ptr)` : le `num_elements` d'un `struct lp_jit_buffer` dont le pointeur est nul), celle de `in_cascadeSplits[i - 1]` dans `selectCascade` (ege `shadow/csm_view.glsl`), à l'itération `i == 0`, dans la branche qu'aucun pixel ne prend. llvmpipe garde le pointeur du descripteur du bloc dans un vecteur par pixel, écrit à l'entrée de la boucle pour les seuls pixels actifs (les autres gardent leur 0 initial) ; une lecture uniforme prend le pointeur du premier pixel actif, **ou du pixel 0 quand aucun ne l'est** : si le pixel 0 du groupe de 8 n'est pas entré dans la boucle (il a sauté la branche des ombres de `surface.frag`, `dot(normal, in_toLight) <= 0`), le pointeur est nul et la lecture faute à l'adresse 8. La frame fautive (le jeu sous gdb) est saine : projection et vue finies (lacet de 40°), 1 lanceur, 2 cascades, coupure à 36,9 m, matrices de lumière finies, aucun NaN ni infini ; le bloc (243 mots) se lit en entier, et le vecteur des pointeurs de descripteur tient son adresse dans le seul pixel actif, 0 dans les 7 autres. D'où la dépendance au chemin : il faut, près de la caméra (cascade 0), une face de `surface.frag` dont un groupe de pixels se partage entre la branche des ombres et l'autre, le pixel 0 dehors. Ni la carte d'ombre ni le nombre d'échantillons n'y sont pour rien : la bissection, les 4 échantillons et `LP_PERF=no_depth` ci-dessus ne faisaient que déplacer ces partages.
- **Preuves** : `night_fog_msaa` (4 échantillons) et la partie de `smoke-vulkan.sh` (1 échantillon) fautent sur la même instruction (`cmp idx, 8(ptr)`, `ptr` nul : `39 4f 08` dans l'une, `41 39 50 08` dans l'autre), sans message de validation avant (synchronisation comprise) ; l'index de cascade borné et des gardes NaN dans le shader (essai local) n'y changent rien (même faute) ; la validation GPU-AV ne sert pas sur lavapipe (ses shaders instrumentés fautent au chargement du jeu, adresse 4). **Reproduction autonome**, sans le jeu, sans gale et sans texture : un programme C Vulkan (un triangle dans une cible 64 × 64, un bloc uniforme `in_cascadeSplits` 5 / 20 / 60, 1 lanceur, 3 cascades) faute à l'adresse 8 à chaque tirage, bloc statique ou dynamique, 1 ou 4 échantillons, avec ou sans test de profondeur, `LP_NUM_THREADS` 0, 1 ou 4, `LP_NATIVE_VECTOR_WIDTH=128`, `GALLIVM_PERF=nopt`, `LP_PERF=no_depth`, avec ce shader de fragment (l'entrée `io_select` va de -1 à +1 sur le triangle, `io_depth` vaut 1) :
  ```glsl
  #version 450
  // lavapipe (Mesa 26.3.1, LLVM 23.1.5) SIGSEGV at address 8 in the fragment JIT. Reduced from a cascaded-shadow shader.
  layout(set = 0, binding = 0, std140) uniform View {
  	float in_cascadeSplits[4];
  	int in_casterCount;
  	int in_cascadeCount;
  };
  layout(location = 0) in float io_select; // > 0 in some pixels of a group of 8 only
  layout(location = 1) in float io_depth;  // below in_cascadeSplits[0]
  layout(location = 0) out vec4 out_Color;

  int selectCascade(float depth) {
  	for (int i = 0; i < in_cascadeCount - 1; i++) {
  		if (depth < in_cascadeSplits[i]) {
  			// no lane takes i != 0 on the first iteration
  			float cascadeNear = (i == 0) ? 0.0 : in_cascadeSplits[i - 1];
  			return depth > cascadeNear ? i : -1;
  		}
  	}
  	return in_cascadeCount - 1;
  }

  void main() {
  	float result = 0.0;
  	if (io_select > 0.0) {
  		int cascade = selectCascade(io_depth);
  		for (int caster = 0; caster < in_casterCount; caster++) {
  			result += float(caster * in_cascadeCount + cascade);
  		}
  	}
  	out_Color = vec4(result, 0.0, 0.0, 1.0);
  }
  ```
  Témoins, **sur ce seul programme de reproduction** : sans la lecture `in_cascadeSplits[i - 1]`, avec `if (true)` au lieu de `if (io_select > 0.0)` (tous les pixels entrent dans la boucle), ou avec la borne proche portée d'une itération à l'autre, plus de faute. **Le jeu a démenti la dernière conclusion** : dans le shader d'ombres du jeu, la borne portée ne suffisait pas (voir les deux contournements ci-dessous). Le rapport en amont (Mesa, lavapipe / gallivm) n'est pas déposé : ce paragraphe et ce shader en sont la matière.
- **Deux contournements, le second a remplacé le premier (2026-12-08, puis 2026-12-09) ; le mécanisme reste inconnu.** (1) Le 2026-12-08, `selectCascade` (ege `shadow/csm_view.glsl`, et `csm.glsl`) portait la borne proche d'une itération à l'autre (`cascadeNear = cascadeFar` en fin de tour) au lieu de relire `in_cascadeSplits[i - 1]` dans une branche ; mêmes valeurs. **Insuffisant** : la faute revenait dans le jeu, sur `in_cascadeSplits[0]`, lue par des pixels qui, eux, **entrent** dans la boucle (à `i == 0`) : ce n'est donc pas la seule lecture dans une branche que les pixels sautent. (2) Le 2026-12-09, `selectCascade` est en ligne droite : trois lectures à indices constants, sans boucle (`RENDER_VULKAN.md`, faits de R6.10). Mesuré : 6 passes sur 6 contre 4 échecs sur 7 avec la boucle. **Ce qu'on ne sait pas** : pourquoi. D'autres lectures de blocs dans des boucles ou des branches tournent sans faute (`sunShadow` lit `in_cascadeCount`, `in_pcfHalfKernel` et les matrices des lumières dans des boucles ; son appelant, `surface.frag:157` de dementia, est dans une branche par pixel) : le correctif est empirique, pas une règle, et rien ne garantit qu'une autre lecture ne refera pas la faute. Un commentaire dans les deux fichiers d'ege dit cela et renvoie ici. **Preuve** : filets GL à **0 px** (dementia `reference-images.sh` 9 scènes `REF_FUZZ=0 REF_MAX_PIXELS=0`, `scene-bench.sh` 5 scènes, ege `scene-check.sh` 6 scènes et la vue `widgetoff` découpée, ewol `ui-reference.sh` 24 scènes, gale `render-api-check.sh`) ; sous Vulkan (lavapipe), les 8 scènes de `reference-images.sh` et les 4 du banc gardent leurs bornes exactes ; **`night_fog_msaa` se dessine**, ses bornes sont mesurées et écrites (banc : 241 px à 1 niveau ou plus, 67 à 2, 44 à 3, 17 à 6, 2 à 11 ; image entière : 239, 67, 44, 17, 2, dont 6 dans le HUD, et 941 px d'alpha sous 255 : des pixels isolés d'arête sur les 4 échantillons résolus, du même genre que les autres scènes), deux exécutions à l'octet, debug ou non ; `smoke-vulkan.sh` avec `SMOKE_SHADOWS=low` et `high`, 600 images, PASS, 0 message, et le défaut du script est de nouveau `high` (les ombres du jeu). Les scripts n'ignorent plus aucune scène : le `SKIP`, la ligne `SKIPPED:` et l'état 3 sont retirés. **Le programme de reproduction reste** (`scratchpad/vkcrash/repro`, dépôt Mesa non déposé) pour un rapport en amont.
- **Les 8 scènes du jeu** (`reference-images.sh compare`, après la remontée de `8a77ed41` et le rebuild de ewol et eFlora) : **0 px**, 8 sur 8, avant le refactor (code non modifié, mêmes dépendances privées) comme après, deux fois.
- **Suite de dementia** (`lourd mvn test`, une fois, avant la revue puis après elle) : **3 539 tests, 0 échec** les deux fois ; `FacadeRatchetTest` aux plafonds exacts (43, 0, 20).

**Cliquets** : inchangés par ce lot (43 / 0 / 20) ; `GameSceneWidget` a 8 `OpenGL.` (comptés comme le cliquet : sans commentaires ni imports ; l'état d'ewol : caméra, effacement de profondeur, mélange du HUD), `SceneFrame` aucun.

**Clôture de R4.5** (R4.5a à R4.5f) :

| sous-lot | ce qu'il fait | `OpenGL.` / caché (plafonds) |
|---|---|---|
| R4.5a | la frame par `SceneView`, `renderAhead` / `render` / `renderAfter`, vignettes par `RenderOptions` | 157 → 145 / 137 |
| R4.5b | les lanceurs d'ombre des arbres et des obstacles par l'API | 145 / 186 → 182 |
| R4.5c | la scène opaque (surface, terrain, lampes, impostors) en shaders natifs, `DrawExtras` | 145 → 101 / 180 → 37 |
| R4.5d | les translucides, l'arme, la lunette, le voile, `over` dans la passe | 101 → 75 / 37 → 28 |
| R4.5e | les repères des vignettes, le labo de carte, les rectangles | 75 → 43 / 28 → 20 |
| R4.5f | la frame hors du widget, le banc GL et Vulkan | 43 / 20 (inchangés) |

Du départ à la fin : `OpenGL.` **157 → 43**, `GlInterop.` **0**, caché (imports de `gale.backend3d`, appels par nom de `ResourceProgram`...) **20** (la mesure a changé de périmètre en R4.5b, les chiffres du tableau sont ceux de chaque section). Rendus à la main (hand-backs) : la façade reste derrière `GlBridge.usable()` et `SceneView.facadeUsable()` ; elle ne sert plus qu'à rendre à ewol son état (caméra, viewport, scissor, test de profondeur, mélange du HUD) et à ce que lit la passe sous GL.

**Ce qui reste** :
- **R4.2 (rendu d'ewol)** : les 8 `OpenGL.` du widget, les 18 d'`InsetRenderer`, les 10 de `LabView` et les 7 de `GlBridge` ; des passes de fenêtre ; le HUD et le menu sur l'API (§4.2). C'est la seule chose qui sépare le banc des 8 scènes du jeu sous Vulkan.
- **R4.6 (éditeurs)** : `WaterPlane`, les éditeurs AWT et GL ; non touchés.
- **R6.10** : `reference-images.sh compare --backend vulkan` d'emblée après R4.2 (les tolérances de ce banc sont la base), puis la partie complète après S1.
- **`night_fog_msaa` sous Vulkan** : le plantage de lavapipe ci-dessus, un défaut du JIT de lavapipe (cause trouvée le 2026-12-08 ; contournement de shader appliqué le même jour, la scène se dessine).

**Ce que R4.2 doit savoir** : `SceneFrame` est la 3D de la frame ; `GameSceneWidget.onDraw` la sépare de l'état d'ewol par trois appels (`frame.draw`, le HUD, `frame.drawInsets`) : c'est la couture où R4.2 pose ses passes de fenêtre. Le rectangle d'ewol entre par `Supplier<PixelRect> fogViewport`, qu'un widget sous R4.2 remplace par le rectangle de sa passe.
