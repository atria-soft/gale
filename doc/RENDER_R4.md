# Lot R4, suite : loader3d et ege sur l'API de rendu

Date : 2026-12-04. Document de conception, à relire **avant tout code**. Il prolonge le lot R4 de `RENDER_BACKENDS.md` (§3)
pour loader3d (R4.1) et ege (R4.3), après le pré-pilote et les pilotes 1, 3 et 4 (`RENDER_API.md` §8). Ce qui y est décidé
n'est pas rediscuté : façade à côté de l'API, set 2 par dessin, profondeur [0, 1] dessin par dessin, appelant sur l'encodeur
avant ses shaders (Q1 à Q5 de `RENDER_API.md` §9). Les chemins `module/…:ligne` renvoient à `develop` au 2026-12-04 (gale
`c59324e`, ege `deb4402`, loader3d `45021fe`, dementia `ac87b768`).

**Pourquoi un fichier à part.** `RENDER_API.md` est la conception de R2 et le journal de ses lots (plus de 1600 lignes) ; R4 touche
sept dépôts et aura les faits de chacun de ses sous-lots, comme R6 dans `RENDER_VULKAN.md`. Les autres parties de R4 (ewol R4.2,
eMapRender R4.4, dementia R4.5, éditeurs R4.6) pourront y ajouter leur section. R4.4 et R4.5 ont leur propre fichier,
`RENDER_R4_GAME.md` (2026-12-05).

## 0. En bref

- **Inventaire** : ege a 166 `OpenGL.` et 2 `GlInterop.` dans 22 fichiers, dont 106 dans le post-process (54) et le kit de labo
  (52). loader3d est à 0 / 0, mais importe `OpenGL.RenderMode` dans 9 fichiers : le cliquet saute les imports, il ne voit ni ces
  types imbriqués ni les 49 imports de `gale.backend3d` d'ege, ni les 63 appels à l'API d'uniforms par nom de `ResourceProgram`.
  Un troisième compteur est nécessaire pour viser « zéro GL hors de `gale.render.gl` ». Les 17 étages de shaders d'ege (+ l'include
  `csm.glsl`) sont tous en `#version 400 core`, aucun natif ; 16 autres dans les échantillons.
- **loader3d décrit, ege dessine** : un maillage donne ses tampons (déjà des `GpuBuffer`, par `ResourceVirtualArrayObject`), sa
  disposition (`VertexLayout.SEPARATE_STREAMS`), ses index (`UINT32`), sa `Topology` et ses couches (`MeshDraw`) ; un matériau donne
  ses facteurs, sa texture et sa topologie (`MaterialDesc`). ege, qui connaît le programme, en fait le `PipelineState` et le set 1
  (écart avec le texte du plan, Q-R4-3).
- **Un graphe de passes minimal dans ege** (`ScenePasses`) : trois phases, `AHEAD` (ombres, silhouettes : hors écran, avant la vue),
  `VIEW` (une seule `ViewPass` par vue, aux étapes ordonnées fond / opaque / transparent / surcouche / appelant), `AFTER` (ce qui lit
  la vue finie : le brouillard de dementia en R4.5) ; des cibles nommées allouées, redimensionnées et rendues par un pool, avec une
  génération qui dit aux sets de se refaire. Le post-process n'interrompt plus la passe de vue (`suspend()`).
- **Sets** : set 0 = `gale:view_scene.glsl` (caméra et ombres, les 12 cartes complétées par une carte factice), écrit une fois par vue
  par ege et partagé avec eMapRender et dementia ; set 1 par matériau (au plus 4 textures + un bloc statique) ; set 2 = bloc `Draw`
  (8 lumières par entité) ; push constants = la transformée.
- **Profondeur** : un seul point de conversion vers [0, 1] (`ClipSpace.zeroToOne` à l'écriture du set 0 et des lanceurs d'ombre) ; etk,
  caméra, picking, cascades, récepteurs et brouillard restent en [-1, 1] côté CPU. Aucun shader ne change pour la profondeur, le
  biais d'ombre non plus sous GL (Q-R4-2).
- **Aucun commit dans dementia ni dans les éditeurs pendant R4.3** : surcharges dépréciées gardées, `ShadowCaster` à double contrat,
  passe de vue ouverte trouvée sans être passée. R4.3 ne croise donc pas le lot de mise en page d'ewol dans ces dépôts.
- **Vulkan** : la première configuration qui tourne est `ege/tools/scene-check.sh --backend vulkan` (une scène d'ege sans ewol,
  fenêtre headless, lavapipe), à la fin de R4.3 ; tout ce qui vit dans une fenêtre d'ewol attend R4.2 ; dementia (R6.10) attend R4.2,
  R4.4 et R4.5.
- **Sous-lots** : R4.1 (loader3d + gale), R4.3a à R4.3h (ege), R4.3i (échantillons, selon Q-R4-5). Questions : Q-R4-1 à Q-R4-5 (§7).

## 1. Inventaire (develop, 2026-12-04)

### 1.1 Compteurs

| Module | `OpenGL.` (cliquet) | `GlInterop.` (cliquet) | imports `gale.backend3d` (non comptés) | API d'uniforms par nom de `ResourceProgram` (non comptée) | shaders hérités / natifs |
|---|---|---|---|---|---|
| loader3d | 0 | 0 | 9, tous `OpenGL.RenderMode` | 8 appels, tous dans du code mort (`Material.draw`) | 0 / 0 |
| ege (`src/main`) | **166** | **2** | 49 dans 26 fichiers (22 `OpenGL`, 9 `OpenGL.Flag`, 8 `OpenGL.RenderMode`, `VertexArray`, `GlState`, `TextureFormat`, `CompareFunc`, `BlendFactor`, `FramebufferAttachment`, `ProgramStatus`, `OpenGL.ShaderType`, `OpenGL.Usage`) | 63 appels (`uniformMatrix/Float/Int/Vector/Color*`, `setTexture*`) + 47 `getUniform` | 17 étages + `shadow/csm.glsl` / 0 |
| `ege/samples` (artefact `ege-sample`, **hors du build racine**, sans cliquet) | 80 | 0 | 16 | — | 16 / 0 |

Pour situer : dementia 157 / 0, eMapRender 5 / 0, eMapFactory et ZeroK 2 / 0 chacun, gale 188 / 21 ; ewol a environ 104 `OpenGL.`
dans `src/main` et **pas de `FacadeRatchetTest`** (seul son cliquet LWJGL existe). `LwjglImportRatchetTest` est à 0 partout et le reste.

### 1.2 loader3d

- **Géométrie** : positions, UV, normales et couleurs en flux séparés, index `int` (`ResourceMesh.generateVBO`, `:917`), rangés dans un
  `ResourceVirtualArrayObject` de gale qui tient **déjà** un `GpuBuffer` par flux et un tampon d'index (`getStreamBuffer`,
  `getIndexBuffer`) ; la façade n'en garde que le VAO (`GlInterop.FacadeVertexArray`) et le dessin (`bindForRendering`, `render`).
  Les couches d'un maillage sont des plages d'index (`listFacesDrawIndex`, `ResourceMesh.render(String)`). Pilote 4 : `getVertexArray()`
  donne ce tableau aux dessinateurs de l'API.
- **Modes** : `Material.setRenderMode` ramène déjà tout à `POINT`, `LINE` ou `TRIANGLE` ; le mode du **maillage**, lui, vaut
  `QUAD_STRIP` par défaut (`ResourceStaticMesh`, `ResourceMesh.clearData:807`) et seuls Emf, HeightMap et Obj le mettent à `TRIANGLE`.
- **Matériaux** : facteurs (ambiant, diffus, spéculaire, brillance), `texture0` (`ResourceTexture2` / `ResourceTextureFile`), mode,
  faces. `Material.draw(ResourceProgram, MaterialGlId)` et `MaterialGlId` n'ont **aucun appelant** dans les dépôts : code mort, seul
  `getRendererId()` de loader3d.
- **Maillages dynamiques** : `ResourceVirtualArrayObject.flush()` passe par `ResourceManager.update` : l'envoi part au début de la frame
  suivante, avant ses dessins, ce que veut la règle d'envoi (`RENDER_API.md` §2.2). `loadToVAO()` / `loadAgainToVAO()` envoient tout de
  suite : leurs appelants sont à vérifier en R4.1.

### 1.3 ege : façade et pont

| Fichier | `OpenGL.` | Ce que ces appels font | Sous-lot |
|---|---|---|---|
| `postprocess/PostProcessResources.java` | 32 | FBO de silhouette brut (framebuffer, renderbuffer, texture R8, `checkFramebufferStatus`), `bindFramebuffer` ×5, viewport, effacements, matrices de la pile | R4.3e |
| `lab/LabView.java` | 31 | rectangles des vues : viewport, scissor, effacements, pile de matrices, drapeaux, `blendFuncAuto` | R4.3g |
| `lab/LabRenderer.java` | 21 | drapeaux, `depthMask`, `blendFuncAuto`, `createFloatBuffer`, `currentProgram`, `forceActiveTexture` ; tableaux `backend3d.VertexArray` | R4.3g |
| `engines/EngineShadow.java` | 13 | vignettes de débogage (`:292`) : viewport, `setTexture2DCompareNone` / `ShadowCompare`, drapeaux | R4.3f |
| `shadow/ShadowMapResources.java` | 11 (+1 `GlInterop`) | dans la passe de profondeur de l'API : test de profondeur, `polygonOffset(1, 1)`, état capturé et rendu (`CallerState`) pour les lanceurs de la façade ; `GlInterop.glName(…, SHADOW)` (`:123`) pour les récepteurs de la façade | R4.3b ; `glName` en R4.4 / R4.5 |
| `widget/Ege3DSceneWidget.java` | 10 | pile de matrices (push, `setMatrix`, pop), viewport, effacements de profondeur, test de profondeur | R4.3h ; l'état rendu à ewol reste jusqu'à R4.2 |
| `render/ViewPass.java` | 8 (+1 `GlInterop`) | côté façade de la passe de vue : `clearFacadeView`, `blendFuncAuto` + `updateAllFlags` après l'API ; `GlInterop.currentTarget` | reste jusqu'à R4.2 et R4.5 |
| `postprocess/AdditiveOverlayEffect`, `OutlineEffect`, `TintOverlayEffect` | 6 + 5 + 5 | blend additif ou `blendFuncAuto`, drapeaux, quad plein écran | R4.3e |
| `engines/EngineSkybox.java` | 6 | `depthFunc(LEQUAL)` puis `LESS`, projection et vue lues dans la pile, dessin du cube (`:193`) | R4.3d |
| `engines/EnginePostProcess.java` | 6 | `getViewportSize`, test et masque de profondeur autour des effets ; `ViewPass.suspend()` (`:74`) | R4.3e |
| les 7 `ComponentRender*` d'ege | 7 | `updateAllFlags` avant le dessin ; le reste passe par `ResourceProgram`, `ResourceTexture2` et le VAO | R4.3c |
| `components/part/TransformRender.java`, `ComponentRenderMeshWireframe.java` | 2 + 2 | projection et vue lues dans la pile de la façade (`TransformRender:28-29`) | R4.3c ; `TransformRender` gardé (déprécié) pour eMapRender et dementia |
| `Environement.java` | 1 | `setCameraMatrix(camera)` avant les engines (`:467`) | pont GL gardé jusqu'à R4.4–R4.6 |

`GlInterop.` : `ShadowMapResources` (le nom GL de chaque carte, lu une fois par texture) et `ViewPass` (`currentTarget`, la cible où
ewol dessine). Usages cachés au cliquet : `ShadowRender` lie les cartes par nom GL sur les unités 2 et suivantes
(`ShadowRender:26`, `:65`) ; `EnginePhysics` et `ComponentPhysics` dessinent par `ResourceColored3DObject` (façade dans gale) ; le labo
par `backend3d.VertexArray`.

**L'ordre du rendu** est la liste des engines (`Environement:83-97`) : gravité, joueur, IA, maillages dynamiques, ombres, skybox,
rendu, post-process, physique (débogage), particules, lumières ; `env.render` appelle `render(delta, camera)` de chacun. Seuls
ombres, skybox, rendu, post-process et physique dessinent. La projection vient de la pile de la façade (posée par l'appelant), la
vue de `setCameraMatrix`.

### 1.4 ege : shaders

| Shaders (`ege/data/…`) | Dessinés par | Lint | Sous-lot |
|---|---|---|---|
| `shadow/depthPass.vert/.frag` | passes d'ombre (pilote 1) | mécanique | R4.3b |
| `wireColor.*`, `simple3D.*` | grille d'`Ege3DSceneWidget` et des échantillons (`ComponentRenderColoredStaticMesh`) | mécanique | R4.3c |
| `skybox.vert/.frag` | `EngineSkybox` | mécanique (`xyww` vaut le plan lointain dans les deux conventions) | R4.3d |
| `postprocess/fullscreenQuad.vert`, `silhouette.*`, `outline.frag`, `maskOverlay.frag` | post-process | mécanique | R4.3e |
| `shadow/debugDepth.frag` (+ `fullscreenQuad.vert`) | vignettes d'ombre | mécanique | R4.3f |
| `lab/labLit.*`, `lab/labLine.*` | kit de labo | `labLit.frag` « à soigner » (`shadow-depth-remap`) | R4.3g |
| `shadow/csm.glsl` (include) | récepteurs : `labLit.frag`, `emaprender/terrain.frag`, échantillons | — | version native à côté en R4.3c, l'héritée supprimée avec son dernier includer (R4.4) |

Aucun n'utilise `gl_FragCoord` ni `gl_FragDepth`. Les programmes que les **appelants** donnent aux composants d'ege restent hérités :
`lampPalette.*` de dementia (lampes, `ComponentRenderMeshPalette`), `basicPalette.*` et `terrainFlat.*` d'eMapRender (objets et terrain
des éditeurs), ceux des échantillons. Ils passent par le dialecte hérité sur GL (`RENDER_API.md` §5.4) jusqu'au lot de leur module.

### 1.5 Ce que les appelants utilisent d'ege et qui change

| Appelant | Ce qu'il appelle | Ce qui change, et quand il s'adapte |
|---|---|---|
| dementia | `Environement.render(delta, nom)` (sans sa `ViewPass`, `GameSceneWidget:518`), `renderShadowMaps`, `EngineShadow` (config, lanceurs, filtre), `ShadowCaster` (`TreeShadowCaster`, `ObstacleShadowCaster` : `backend3d.VertexArray`), `ShadowRender` (2 fichiers), `ViewPass` (9), `ShaderAssembler` (5), `ComponentRenderMeshPalette` (lampes), `EngineSkybox` / `EngineRender` appelés un par un (`InsetRenderer:93`, `:449`), kit de labo, caméra et projection | rien à faire en R4.3 (surcharges gardées, passe de vue trouvée seule, double contrat des lanceurs) ; adoption en R4.5 : `render(delta, SceneView, view)`, lanceurs sur l'API, récepteurs sur le set 0 |
| eMapRender | `ComponentRender` (`ComponentRenderTerrain`, `ComponentRenderMeshTextured`) avec `RenderContext`, `TransformRender`, `LightRender`, `ShadowRender`, `ShaderAssembler` ; `EngineShadow.getShadowTextureId` / `getLightSpaceMatrix` ; `ShadowCaster` (`ComponentTerrainGeometry`) ; `csm.glsl` | rien en R4.3 ; R4.4 : terrain natif sur le set 0 (`gale:view_scene.glsl`), lumières par `ege:lights.glsl`, lanceur sur l'API |
| eMapFactory, ZeroK | `Ege3DSceneWidget` (`onDraw` → `super.onDraw()`, `onDrawScene`), `ComponentRenderMeshPalette` / `FlatColor` / `Wireframe` (programmes d'eMapRender), `ComponentPostProcess` + `OutlineEffect` / `AdditiveOverlayEffect`, `ResourceColored3DObject` de gale (12 et 16 fichiers) | rien à commettre en R4.3, vérifiés à l'exécution ; R4.6 : outils et marqueurs par `ShapeRenderer` (R4.3f), programmes natifs |
| eFlora, eArchi (labos) | `LabView`, `LabMesh`, `LabText`, `LabControls`… | rien : le kit garde son API publique (R4.3g) |

### 1.6 Ce que les images de dementia couvrent d'ege

Les 6 scènes voient : les passes d'ombre (pilote 1) et les lampes comme lanceurs (entités à maillage, filtre `SunShadows:133`) ; le
chemin des composants (corps de lampes : `ComponentRenderMeshPalette` + `lampPalette`, `LightRender`, `ShadowRender`, `TransformRender`) ;
la `ViewPass`. Elles ne voient **ni** la skybox (dementia a son ciel), **ni** le post-process, **ni** les composants texturés à
matériaux, **ni** le labo, **ni** les vues de débogage, **ni** le fil de fer. D'où un filet propre à ege (§5.1, Q-R4-4).

## 2. loader3d sur l'API (R4.1)

### 2.1 Géométrie

```java
/** What a drawer of the render API needs to draw a mesh: buffers, layout, indices, topology, layers. */
public record MeshDraw(VertexLayout layout, List<GpuBuffer> streams, GpuBuffer indices, IndexType indexType, int count,
		Topology topology, Map<String, IndexRange> layers) {}
public record IndexRange(int first, int count) {}
```

- **Tampons** : ceux de `ResourceVirtualArrayObject` (un `GpuBuffer` par flux, `STATIC` au premier envoi, `DYNAMIC` avec marge
  ensuite). Pas de copie ni d'entrelacement : la disposition est `VertexLayout.SEPARATE_STREAMS` (emplacements 0 position, 1 UV,
  2 normale, 3 couleur, ceux des shaders d'aujourd'hui), un flux absent n'est pas lié. gale gagne `ResourceVirtualArrayObject.drawInfo()`
  (flux, tampon d'index, compte, indexé ou non : leçon (2) du pilote 4) ; loader3d y ajoute topologie et couches
  (`ResourceStaticMesh.drawInfo()`). Entrelacer les flux est une optimisation pour plus tard, sans effet sur les pixels.
- **Index** : `UINT32`, comme les `int[]` d'aujourd'hui. `UINT16` sous 65 536 sommets diviserait la mémoire des index par deux, sans
  effet sur les pixels : plus tard, si un profil le demande.
- **Topologie** : `gale.render.Topology` remplace `OpenGL.RenderMode` dans l'API de loader3d (`Material`, `ResourceStaticMesh.mode`).
  La conversion se fait au chargement : `QUAD`, `QUAD_STRIP`, `POLYGON`, `TRIANGLE_FAN`, `TRIANGLE_STRIP` en `TRIANGLES` (les faces sont
  déjà des triangles), `LINE_STRIP`, `LINE_LOOP` en `LINES`. Le défaut `QUAD_STRIP` du maillage devient `TRIANGLES`, avec un avertissement
  au premier dessin d'un maillage qui ne l'a jamais posé (R4.1 vérifie qu'aucun maillage dessiné n'en dépend). Les surcharges en
  `RenderMode` restent, dépréciées et converties, jusqu'à ce que leurs appelants (ege `MeshGenerator`, `ComponentDynamicMeshsVoxelMap`)
  passent à `Topology` (R4.3c).
- **Dessin hérité** : `bindForRendering` / `render` / `unBindForRendering` restent (dépréciés) tant qu'un appelant dessine par la façade ;
  ils partent avec la façade.

### 2.2 Matériaux

```java
/** A material as data: factors, texture, topology; version() changes with any setter. */
public record MaterialDesc(Vector4f ambient, Vector4f diffuse, Vector4f specular, float shininess, ResourceTexture2 texture,
		Topology topology, long version) {}
```

loader3d **décrit** le matériau ; il ne fait ni pipeline ni set : le `PipelineState` dépend du programme et de l'état de la passe,
la disposition du set 1 du programme, que seul le dessinateur (ege) connaît. `Material.draw` et `MaterialGlId` sont supprimés (code
mort). C'est un écart avec le texte du plan (« matériaux → `PipelineState` + set 1 » dans loader3d) : Q-R4-3.

### 2.3 Textures, samplers, durée de vie

- **Texture** : possédée par `ResourceTexture2` (compte de références de gale) ; `getTexture()` rend la `GpuTexture`, **refaite** quand
  l'image change de taille ou de périphérique (`ResourceTexture2.updateContext`) : un set qui la lie compare l'identité de la
  `GpuTexture` à chaque liaison et se refait si elle a changé.
- **Sampler** : jamais possédé par l'appelant, `device.sampler(desc)` met en cache par description. La description est celle que la
  texture applique aujourd'hui sous la façade (filtre, répétition : `ResourceTexture2.samplerDesc()`, rendue publique en R4.1), sinon
  les pixels changent.
- **Set 1 d'un matériau** : possédé par ege (§3.3), il garde (`keep()`) la `ResourceTexture2` qu'il lie et la rend (`release()`) quand il
  est détruit : un set ne survit pas à ses textures (`RENDER_API.md` §2.7).
- **Bloc du matériau** : un `GpuBuffer` `UNIFORM` `STATIC` de 64 o fait au premier dessin ; un changement de facteurs (éditeurs) fait un
  nouveau tampon et l'ancien part par `destroyLater` : rare, et la règle d'envoi (un envoi par frame avant les dessins) ne s'applique pas.

### 2.4 Destruction différée

Tout objet GPU part par `destroyLater` (exécuté quand la frame `index + framesInFlight` commence) ; `Resource.release()` reste valable
de n'importe quel fil. Le maillage ne détruit rien lui-même : ses tampons sont ceux du `ResourceVirtualArrayObject`, qui les rend au
périphérique ; une `MeshDraw` gardée au-delà de sa frame est une faute (la validation commune refuse un objet détruit).

## 3. ege sur l'API (R4.3)

### 3.1 Le graphe de passes minimal

```java
/** The passes of a scene's views, declared once by the engines, run in each frame. */
public final class ScenePasses {
	/** Size the targets of the view (nothing when unchanged), then record the AHEAD passes it wants. */
	public void renderAhead(final Frame frame, final SceneView view);
	/** Record the steps of the VIEW phase into the open pass of the view (not the AFTER passes). */
	public void renderView(final Frame frame, final SceneView view, final ViewPass pass);
	/** Record the AFTER passes, which read the finished view: the owner of the view calls it once its own draws are done. */
	public void renderAfter(final Frame frame, final SceneView view, final ViewPass pass);
	/** Give back every target and set (destroyLater). */
	public void release();
}
public interface ScenePass {
	String name(); Phase phase(); Step step(); List<String> reads(); List<TargetSpec> writes();
	boolean wanted(final SceneView view);
	void record(final PassContext context);
}
public enum Phase { AHEAD, VIEW, AFTER }
/** Order of the draws inside the one pass of the view. */
public enum Step { BACKGROUND, OPAQUE, TRANSPARENT, OVERLAY, CALLER }
public record TargetSpec(String name, TextureFormat format, TargetSize size, int samples, StoreOp depthStore) {}
public sealed interface TargetSize permits TargetSize.Fixed, TargetSize.OfView {}
/** Camera, projection in [-1, 1] (etk), viewport: what a view needs, without the facade's matrix stack. */
public record SceneView(String name, Camera camera, Matrix4f projection, PixelRect viewport) {}
```

- **Déclaration** : chaque engine qui dessine déclare ses passes une fois (`Engine.declare(ScenePasses.Builder)`) ; l'ordre des
  engines reste l'ordre de déclaration. R4.3a enveloppe les engines actuels dans des étapes « héritées » qui appellent leur
  `render(delta, camera)` : rien ne change de place, chaque sous-lot remplace ensuite une étape.
- **Validation à la construction** : une entrée lue a été écrite par une passe d'une phase antérieure (ou par une passe `AHEAD`
  antérieure) ; une passe `VIEW` ne lit jamais une cible de la vue elle-même (gale le refuse aussi au dessin). Pas de tri, pas
  d'élimination de passes : `wanted()` suffit (pas de lanceur, pas de carte ; pas d'effet, pas de silhouette).
- **`renderAhead` et `renderView` vont par paire, par vue** : les cartes d'ombre des engines sont un seul jeu (`EngineShadow` retient la caméra
  dont il a dessiné les cartes) ; un `renderAhead` d'une autre vue, dans la même frame, avant le `renderView` de la première, les lui
  écraserait. `ScenePasses` le refuse (`IllegalStateException`) ; une vue dessinée sans `renderAhead` (un inset, qui dessine ses cartes dans sa
  vue) n'entre pas dans la paire. Les `AFTER` ne sont pas lancées par `renderView` : le propriétaire de la vue dessine encore après les pas
  (`onDrawScene`, le combat et les obstacles de dementia), la vue n'est finie qu'après, il appelle `renderAfter`.
- **Cibles** : un pool par `ScenePasses` fait une `RenderTarget` par `TargetSpec` écrite, à sa taille (`Fixed` : les cartes d'ombre, de
  `ShadowConfig` ; `OfView` : la taille de la vue ; la clé d'une cible fixe et celle d'une cible `OfView` ne se confondent jamais) ; `ensureSize` à chaque `renderAhead`, l'ancienne texture par `destroyLater`, une
  taille nulle ignorée. La profondeur suit les capacités (`DEPTH24`, sinon `DEPTH32F`, comme `SceneTarget` au pilote 3). Chaque cible a
  une **génération** : un `SetCache` d'ege refait les sets qui l'échantillonnent quand elle change (leçon (3) du pilote 3, dans ege
  une fois pour tous ses dessinateurs). Les cibles `Fixed` sont celles de l'`Environement` (une caméra principale par frame), les cibles
  `OfView` sont par vue (nom de la `SceneView`) ; `release()` à la fin de l'`Environement` ou du widget, et une vue absente plusieurs
  frames de suite rend les siennes.
- **Passes d'ege**, une fois R4.3 fini :

| Passe | Phase / étape | Lit | Écrit | Aujourd'hui |
|---|---|---|---|---|
| `shadow.c.k` (corps c ≤ 3, cascade k ≤ 4) | `AHEAD` | — | `shadowMap.c.k`, profondeur, `Fixed` (résolution de `ShadowConfig`) | pilote 1, cibles dans `ShadowMapResources` |
| `silhouette.e` (une par entité à effets) | `AHEAD` | — | `silhouette.e` R8 + profondeur (`DONT_CARE`), `OfView` | FBO de la façade, au milieu de la vue |
| `skybox` | `VIEW` / `BACKGROUND` | cube (set 1) | la vue | `EngineSkybox`, façade |
| composants (`EngineRender`), fil de fer | `VIEW` / `OPAQUE` | `shadowMap.*` (set 0) | la vue | composants par la façade ; fil de fer déjà sur l'API |
| (vide dans ege) | `VIEW` / `TRANSPARENT` | — | la vue | — (les effets de combat de dementia, R4.5) |
| effets de post-process | `VIEW` / `OVERLAY` | `silhouette.e` (set 1) | la vue | quads plein écran par la façade, après `suspend()` |
| débogage physique, vignettes d'ombre | `VIEW` / `OVERLAY` | `shadowMap.*` (sampler qui ne compare pas) | la vue | `ResourceColored3DObject`, bascule de comparaison |
| dessin de l'appelant (`onDrawScene`, outils des éditeurs) | `VIEW` / `CALLER` | — | la vue | façade dans la passe (inchangé jusqu'à R4.6) |
| (rien dans ege) | `AFTER` | la vue résolue | la fenêtre | — (le brouillard de dementia, R4.5) |

Les silhouettes passent **avant** la vue : elles ne lisent pas la vue (leur profondeur est la leur, pour l'auto-occultation), donc
plus de passe de vue interrompue (`suspend()` puis réouverture en `LOAD`, et la restitution qui va avec). Une cible par entité à
effets garde les pixels d'aujourd'hui quand deux contours se chevauchent (un masque commun les fondrait) ; il y en a une ou deux
(sélection, aperçu de pose).

### 3.2 La passe de vue dans le graphe

La phase `VIEW` est **une** `ege.render.ViewPass` (leçon (1) du pilote 4 : une classe, pas de passe de vue dans gale) :

- **Qui l'ouvre** : `Ege3DSceneWidget` et `scene-check` l'ouvrent eux-mêmes (`renderAhead`, puis `ViewPass.open(rect)`, puis
  `renderView`) ; dementia ouvre la sienne (vue principale, `SceneTarget` hors écran, insets, labo) et appelle `env.render`. Pour que
  dementia n'ait rien à changer en R4.3, `ViewPass` retient la **passe ouverte** du fil de rendu (`ViewPass.current()` : une pile par fil, la passe est
  posée une fois qu'elle a commencé, retirée à la fermeture, et la plus intérieure est la courante : la passe extérieure revient quand
  l'intérieure se ferme ; une passe fermée, ou d'une frame antérieure que personne n'a fermée, ne revient jamais) ; `env.render(delta, nom)` et
  l'appel direct d'un engine (`InsetRenderer` : `Environement.getViewPass()` lit la passe donnée, sinon `ViewPass.current()`) la prennent quand on
  ne leur en donne pas.
- **La projection** : `env.render(delta, SceneView, view)` la reçoit ; la surcharge d'aujourd'hui (`render(delta, nom[, view])`) lit la
  pile de la façade (`SceneView.fromFacade`, GL seulement, dépréciée), jusqu'à ce que dementia passe sa `SceneView` (R4.5).
- **Étapes** : dans l'ordre de `Step`, sans fermer la passe entre elles. Le fond et l'opaque d'abord par l'API, puis `handToFacade()`
  avant la première étape qui dessine encore par la façade (règle du pilote 3) ; un dessin de l'API après la façade reste permis et
  coûte une restitution (§3.8).
- **`suspend()`** ne sert plus à ege après R4.3e ; il reste, déprécié, pour un dessinateur de la façade qui lierait un framebuffer.

### 3.3 Sets et push constants

| Fréquence | Où | Contenu | Écrit par |
|---|---|---|---|
| par vue | **set 0** (`gale:view_scene.glsl`) | bloc `View` : `in_matrixProjection` (en [0, 1], §3.7), `in_matrixView`, `in_lightSpaceMatrix[12]`, `in_cascadeSplits[4]`, comptes, PCF ; binding 1 : `in_shadowMap[12]` (sampler `SHADOW`) | ege, une fois par vue (`ViewSet0`), partagé par tous les programmes natifs de la vue : ceux d'ege, du terrain d'eMapRender (R4.4) et de dementia (R4.5) |
| par matériau | **set 1** | au plus **4 textures** (les 12 cartes du set 0 prennent 12 des 16 unités d'un étage, `RENDER_API.md` §5.2) + bloc statique `Material` (ambiant, diffus, spéculaire, brillance : 64 o) | ege (`MaterialSets`, depuis `MaterialDesc`, `ComponentTexture`, la palette) |
| par dessin | **set 2**, bloc `Draw` | `Light in_lights[8]` + comptes (≤ 1 Ko) | ege (`LightBlock`, depuis `EngineLight.getNearest`) |
| par dessin | **push constants** | `in_matrixTransformation` (64 o), plus une couleur pour la couleur unie | ege |

- **Les 12 cartes, toujours** : Vulkan exige un descripteur valide à chaque élément du tableau. Les cartes absentes (moins de corps ou
  de cascades, insets sans ombre) sont une **carte factice** 1×1 en profondeur 1 (toute comparaison rend « éclairé ») ; le set 0 se
  refait quand une carte change de génération ou que la liste change. Même chose sous GL : un set de l'API exige tous ses membres.
- **Partage avec eMapRender et dementia** : un programme natif inclut `gale:view_scene.glsl` (le build refuse un set 0 qui s'en
  écarte) ; ege expose le set 0 de la vue (`ViewPass.sceneSet()` ou `RenderContext`) pour qu'un dessinateur hors d'ege le lie tel quel.
  Les soleils, l'ambiance et le brouillard de dementia n'y sont pas : ils restent dans le `Draw` des programmes qui les lisent ; s'ils
  doivent entrer au set 0, c'est un changement de `view_scene.glsl` et de `ViewScene` dans gale, décidé avec R4.5.
- **Lumières** : un include `ege:lights.glsl` déclare `struct Light` (std140, 80 o) et la partie lumières du `Draw`, pour ege et le
  terrain d'eMapRender ; le nom du rayon diffère aujourd'hui (`radius` chez ege, `range` chez eMapRender) : l'écrivain écrit par nom et
  ignore le membre absent (`UniformRef` `ABSENT`), les shaders s'alignent quand ils deviennent natifs.
- **Deux dialectes, un écrivain** : un programme hérité sur GL a tous ses uniforms libres dans `Draw` (set 2) et ses samplers dans le
  set 1, cartes d'ombre comprises (13 textures pour un récepteur hérité : permis, set 1 sous 16) ; un natif a le set 0. L'écrivain
  d'ege (`DrawBinder`) résout chaque nom une fois (`program.uniform("in_matrixView")` dit le set) et écrit dans le bon `UniformData` :
  le même code sert `lampPalette` hérité et un programme natif, comme `WireframeRenderer` au pilote 4.
- **`csm.glsl`** : une version native (`ege:shadow/csm_view.glsl`, fonctions seules, déclarations prises au set 0) s'ajoute en R4.3c ;
  l'héritée reste pour ses includers hérités (terrain d'eMapRender, échantillons) et part avec le dernier.

### 3.4 Pipelines

- **Clé** : `PipelineState(programme, disposition, topologie, raster, profondeur, blend)` ; un cache par dessinateur (quelques dizaines de
  pipelines pour tout ege), jamais haché par dessin.
- **État** : celui que la façade applique aujourd'hui à ces dessins, sinon les pixels changent. Composants : `TRIANGLES` (ou la topologie
  du matériau), sans culling, `LESS_WRITE`, et le blend que l'appelant laisse : ewol laisse le blend actif en `ALPHA` pour ses widgets,
  d'où `ALPHA` au fil de fer du pilote 4 ; R4.3c le vérifie par composant (sonde de l'état appliqué de `GlStateCache`). Skybox :
  `DepthState(test, écriture, LEQUAL)`. Lanceurs : sans couleur, `DepthBias(1, 1, 0)`. Effets : `ALPHA`, `ADDITIVE` ou la teinte,
  profondeur coupée.
- **Ordre** : celui des composants, sans regroupement « API d'abord » : avec le blend `ALPHA`, réordonner des dessins opaques change un
  pixel dès qu'un fragment sort un alpha < 1 (le plus proche, dessiné d'abord, cache alors le plus loin au lieu de se mélanger dessus).
  Les restitutions que cela coûte sont mesurées (§3.8) ; un regroupement ne viendrait que pour des programmes prouvés opaques.

### 3.5 Ombres

- **Lanceurs** : `ShadowCaster` garde `renderShadowDepth()` (façade : dementia, eMapRender, labo jusqu'à R4.3g) et gagne
  `renderShadowDepth(ShadowDepthDraw)` (API : l'encodeur de la passe, un pipeline par disposition de sommets, la transformée en push
  constants). Une passe peut mêler les deux (façade dans une passe de l'API, `RENDER_API.md` §4) : les lanceurs de l'API d'abord, puis
  ceux de la façade avec son polygon offset (1, 1), le même biais que `DepthBias(1, 1, 0)`.
- **`depthPass` natif** : push constants `in_lightSpaceMatrix` + `in_matrixTransformation` = 128 o, la limite garantie par Vulkan ; la
  multiplication garde l'ordre du shader d'aujourd'hui (pas de matrice pré-multipliée sur le CPU, qui changerait les derniers bits).
- **Récepteurs** : ceux d'ege lient le set 0 (R4.3c) ; ceux de la façade (eMapRender, dementia) gardent `getShadowTextureId` et
  `GlInterop.glName` jusqu'à R4.4 et R4.5. Les vignettes de débogage lisent la même texture par un sampler qui ne compare pas
  (`NEAREST_CLAMP`) au lieu de basculer la comparaison de la texture (`RENDER_API.md` §2.3).

### 3.6 Skybox, post-process, débogage, labo

- **Skybox** : programme natif, cube au set 1, projection et vue tournée au `Draw` (pas le set 0 : la rotation se multiplie sur le CPU
  comme aujourd'hui, l'arithmétique reste la même ; la skybox ne reçoit pas d'ombre).
- **Post-process** : silhouettes en `AHEAD` (§3.1), effets en `OVERLAY` par des quads plein écran qui échantillonnent la silhouette
  (set 1, refait à sa génération) ; plus de FBO ni de renderbuffer de la façade ; les cibles hors écran ne sont pas retournées sous
  Vulkan (`RENDER_API.md` §7), les coordonnées du quad restent justes.
- **Débogage** (sémantique de `ShapeRenderer` différente de l'ancien `ResourceColored3DObject`, à savoir pour les lots des éditeurs et de dementia) : (1) l'ancien objet gardait le mélange de l'appelant pour une couleur opaque : un `ALPHA` laissé par ewol dessinait à 30 % (l'alpha 0,3 du programme hérité) ; `ShapeRenderer` pose son mélange (`OPAQUE` pour alpha 1, `ALPHA` sinon), il dessine donc plein. (2) `depthtest=false` de l'ancien objet gardait le test de profondeur de l'appelant ; ici `false` coupe le test (et l'écriture). (3) L'ancien objet laissait le test de profondeur coupé après un dessin testé ; ici l'état est celui du pipeline, rien ne reste (ewol reprend son état par ses propres appels). Un appelant qui comptait sur l'un de ces comportements change d'image : à revoir dans chaque lot d'adoption. `ShapeRenderer` d'ege, sur l'API (sommets dans l'anneau de la frame, un pipeline par topologie et par test de
  profondeur), remplace `ResourceColored3DObject` pour `EnginePhysics` et `ComponentPhysics` ; les éditeurs (12 et 16 fichiers) et
  dementia (4) l'adoptent dans leurs lots, puis la classe de gale part avec la façade.
- **Labo** : `LabRenderer` met ses couches dans des `GpuBuffer` (`DYNAMIC` refaits quand le contenu change, l'anneau pour la surcouche
  refaite à chaque frame), `labLit` / `labLine` natifs, translucides en `ALPHA` sans écriture de profondeur ; `LabView` ouvre une
  `ViewPass` par rectangle de vue (principale et vignettes : l'effacement et le scissor deviennent ceux de la passe). Ne restent que les
  appels qui rendent à ewol l'état qu'il attend (pile de matrices, test de profondeur), jusqu'à R4.2.

### 3.7 La profondeur [0, 1] et ses conséquences

- **Un seul point de conversion** : le côté CPU reste en [-1, 1] (etk, `ProjectionPerspective`, picking `:45-46`, ajustement des
  cascades `ShadowCascade:205`, frustum de dementia) ; ege convertit là où un dessin de l'API reçoit une matrice : la projection du
  bloc `View` (`ClipSpace.zeroToOne`), la matrice lumière des lanceurs de l'API (depuis 8.7 : convertie dans leur shader, après
  le produit, pas sur le CPU). Même profondeur fenêtre à quelques bits près
  (`RENDER_API.md` §7), donc tampons partagés avec les dessins de la façade, et Vulkan reçoit ce qu'il attend.
- **Récepteurs** : `in_lightSpaceMatrix` reste en [-1, 1] au set 0. Un récepteur ne rastérise pas : il calcule une position et la
  compare à une profondeur fenêtre, `z * 0.5 + 0.5` reste juste quelle que soit la convention du lanceur qui a écrit la carte. Les 7
  `shadow-depth-remap` du lint ne sont donc plus un changement forcé (écart avec l'« Écart 2 » du pilote 1, qui attendait que tous les
  lanceurs passent en ZO avec leurs récepteurs).
- **Brouillard de dementia** : il lit la profondeur résolue, une profondeur fenêtre identique dans les deux conventions ;
  `depth * 2 - 1` avec l'inverse de la projection [-1, 1] reste juste. Passer à l'inverse ZO sans le `* 2 - 1` est une réécriture
  équivalente, à faire ensemble ou pas du tout (leçon (5) du pilote 3) ; R4.3 n'y touche pas.
- **Biais d'ombre** : le polygon offset s'applique en profondeur fenêtre, après la transformation du viewport : `DepthBias(1, 1, 0)` vaut
  `glPolygonOffset(1, 1)` dans les deux conventions. Sous Vulkan, même unité en `DEPTH24` ; en `DEPTH32F` (pas de D24 sur le
  périphérique) l'unité dépend de l'exposant de la profondeur du triangle : bords d'ombre un peu différents, absorbés par la tolérance
  GL contre Vulkan. Le biais du shader (`computeBias`) ne change pas.
- **Z inversé** : hors de R4 ; il demanderait des projections ZO dans etk, un effacement à 0, `GREATER`, le picking, les cascades, les
  récepteurs et le brouillard (option (b) de Q-R4-2).

### 3.8 Le coût des restitutions

Chaque passage d'un dessin de l'API à une entrée de la façade dans une passe coûte une restitution (un diff du suivi d'état, sans
`glGet`) ; une passe où seule la façade dessine n'en coûte aucune (pilote 1). Valeurs mesurées aujourd'hui par la sonde locale
(`GlStateCache.handBackCount()`, non commise) : `village_day` 1 par frame, `night_fog` 2, `range` et `range_impacts` 6, éditeurs 0 (vue
finale) ou 1 (fil de fer).

| Moment | Ce qui s'ajoute ou part | Ordre de grandeur |
|---|---|---|
| R4.3b | une passe d'ombre où un lanceur de la façade (arbres, obstacles, terrain) suit un lanceur de l'API (lampes) | +1 par cascade dessinée : `village_day` 1 → 4 |
| R4.3c | dans la vue, un composant de l'API (lampe) suivi d'un dessin de la façade (terrain d'eMapRender, obstacles, combat) | +1 par vue de scène ; éditeurs 0 → 1 (`onDrawScene` après les composants) |
| R4.3e | la passe de vue n'est plus coupée par le post-process ; une passe de silhouette par entité à effets, avant la vue | **mesuré +1** par entité à effets et par frame dans les éditeurs (2 → 3 retours à la façade) : le plan attendait −1, il ne comptait pas la passe de silhouette (§8.8) |
| R4.4, R4.5 | lanceurs et composants d'eMapRender et de dementia sur l'API | les passes d'ombre reviennent à 0 ; la vue garde la restitution de l'appelant |
| R4.2, R4.6 | ewol et les outils des éditeurs sur l'API | 0 ; puis la façade disparaît |

Chaque sous-lot donne ces comptes dans ses faits. Ordre de grandeur : quelques microsecondes par frame au pire, négligeable à côté
des dessins ; ce qui compterait, ce serait une restitution par entité, que l'ordre des composants évite tant que les entités d'un
même type se suivent (à vérifier dans les faits de R4.3c).

### 3.9 ege sous Vulkan

Sous Vulkan, la façade et `GlInterop` lèvent (`FacadeMode`), un programme hérité est refusé, et la fenêtre n'est cible d'un `blit`
qu'à un échantillon (`RENDER_VULKAN.md` §9.1). Ce qu'il faut pour qu'ege y tourne, et ce qui le permet :

- tous ses dessinateurs sur l'API, **tous ses programmes natifs** (ceux d'ege en R4.3b–g ; ceux que l'appelant donne aux composants
  doivent l'être aussi : c'est pourquoi `scene-check` a ses propres shaders natifs) ;
- pas de pile de matrices de la façade : `SceneView` porte la projection (`SceneView.fromFacade` n'existe que sous GL) ;
- la carte factice (§3.3), la profondeur choisie dans les capacités, l'indexation dynamique de `in_shadowMap` (`shaderSampledImageArrayDynamicIndexing`,
  exigée par le backend Vulkan) ;
- aucun `blit` vers la fenêtre (les effets sont des dessins) ; `ViewPass.open(device, frame, rect, couleur)` sans façade va dans la
  fenêtre de la frame (MSAA et résolution par gale).

| Configuration | Sous Vulkan | Ce qui manque |
|---|---|---|
| `ege/tools/scene-check.sh --backend vulkan` : une application gale sans ewol qui dessine des scènes d'ege, `-Dgale.window=headless`, lavapipe | **oui depuis R4.3h (§8.10) : la première**, les 4 scènes | — |
| `render-api-check`, `vk-*-check` de gale | oui (R6) | — |
| `Ege3DSceneWidget`, labo d'ege, échantillons (fenêtres ewol) | non : ewol lève au premier `OpenGL.clear` | R4.2 ; le labo interactif aussi S1 (entrées SDL3) |
| éditeurs | non, par décision (AWT + GL, `RENDER_BACKENDS.md` R6bis) | — |
| dementia (6 scènes, partie complète) | non | R4.2, R4.4, R4.5 et leurs shaders natifs ; partie complète : S1 (R6.10) |

`scene-check` est pour ege ce que le banc du ciel est pour dementia (`RENDER_VULKAN.md` §8.4) : le premier dessin d'ege sous Vulkan,
comparé au même dessin sous GL avec une tolérance mesurée par scène.

### 3.10 Compatibilité pendant la migration

- **Gardé, déprécié, jusqu'au lot de l'appelant** : `Environement.render(delta, nom[, view])` et `renderShadowMaps` (dementia, R4.5),
  `TransformRender`, `LightRender`, `ShadowRender`, `MaterialRender` et `RenderContext` hérité (eMapRender R4.4, dementia R4.5),
  `ShadowCaster.renderShadowDepth()` (R4.4, R4.5), `EngineShadow.getShadowTextureId` (R4.4, R4.5), surcharges en `RenderMode` de loader3d
  (R4.3c), `ViewPass.suspend()` (fin de R4).
- **Pont GL** : tant qu'un `ComponentRender` hérité peut dessiner (`ComponentRenderTerrain`, `ComponentRenderMeshTextured`),
  `Environement.render` pose encore la projection et la vue dans la pile de la façade, sous GL seulement.
- **Fin de R4 pour ege et loader3d** : les trois compteurs à 0 (`OpenGL.`, `GlInterop.`, hérités cachés), plus aucun `getRendererId`,
  `getShadowTextureId` ni `getGLID`, le dialecte hérité inutile à ege. Les surcharges dépréciées partent avec la façade.

## 4. Sous-lots

Chaque sous-lot fait un ou deux commits par dépôt, garde tous les builds verts, et laisse les **6 scènes de référence de dementia à
0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`). Aucun n'est déclaré « change les pixels » : un écart est regardé, expliqué et montré à
l'utilisateur, jamais réenregistré sans son accord. Les éditeurs sont vérifiés **à l'exécution** comme au pilote 4 (les deux, sous
Xvfb, `-Dgale.glDebug=true` + `MESA_DEBUG=1`, les quatre modes de vue avant et après, 0 px ou un écart expliqué, aucune erreur GL).
« scene-check » = les scènes d'ege de §5.1 à 0 px ; « sonde » = les restitutions par frame de §3.8, données dans les faits.

| Lot | Dépôts, commits | Contenu | Prouvé par | Cliquets (estimés) |
|---|---|---|---|---|
| **R4.1** maillages et matériaux (**fait**, §8.1) | gale 1, loader3d 2 | gale : `ResourceVirtualArrayObject.drawInfo()`, `ResourceTexture2.samplerDesc()` public. loader3d : `MeshDraw`, `Topology` (conversion au chargement, défaut `TRIANGLES`, surcharges `RenderMode` dépréciées), `MaterialDesc` + `version()`, suppression de `Material.draw` / `MaterialGlId` ; troisième compteur du cliquet ; vérification de `loadToVAO` | tests sur `NullDevice` (tampons vivants, disposition, comptes, couches, table de conversion, maillage dynamique après `flush`, aucun envoi après un dessin dans la frame) ; scènes 0 px ; éditeurs inchangés | loader3d 0 / 0 ; hérités cachés 17 → ≈ 3 (les surcharges `RenderMode` dépréciées) |
| **R4.3a** socle et filet d'ege | ege 2 | `SceneView` ; `ScenePasses` (phases, étapes, `TargetSpec`, pool, générations, validation) enveloppant les engines tels quels ; `renderAhead` (= `renderShadowMaps`, l'ancien nom délègue) ; `ViewPass.current()` ; `ViewSet0` (bloc `View`, carte factice, `SetCache`) ; `DrawBinder` ; troisième compteur du cliquet. Second commit : `SceneCheckApplication` (sources de test), `tools/scene-check.sh record|compare`, références (Q-R4-4) | `NullDevice` : `ScenePassesTest` (ordre, lecture avant écriture refusée, tailles, génération au redimensionnement, `release` → `destroyLater`), `ViewSet0Test` (offsets = `ViewScene`, conversion ZO, factices), `DrawBinderTest` (réflexions native et héritée) ; scènes 0 px ; scene-check enregistré, deux tirages identiques | ege 166 / 2 ; hérités cachés mesurés (≈ 115) |
| **R4.3b** lanceurs d'ombre (**fait**, §8.3) | ege 1–2 | `depthPass` natif (le `pom` d'ege gagne `shader-check` / `shader-build`) ; pipelines par disposition avec `DepthBias(1, 1, 0)` ; lanceurs à maillage d'ege par `MeshDraw` ; `ShadowCaster` à double contrat ; cibles d'ombre dans le pool ; matrice lumière ZO pour les seuls lanceurs de l'API | `TestEngineShadowPass` étendu (lanceurs de l'API enregistrés, push constants, mélange avec la façade) ; scènes 0 px, `village_day` et `night_fog` aussi sous `gale.glDebug` ; scene-check 0 px ; sonde | ege ≈ 161 / 2 |
| **R4.3c** composants de rendu (**fait**, §8.4) | ege 2 | un `MeshDrawer` pour les 7 `ComponentRender*` (programme natif ou hérité, set 0, set 1 `MaterialSets`, set 2 `LightBlock`, push) ; `wireColor`, `simple3D` natifs ; `ege:lights.glsl`, `ege:shadow/csm_view.glsl` ; parties héritées dépréciées gardées ; `SceneView.fromFacade` ; `MeshGenerator` et `ComponentDynamicMeshsVoxelMap` sur `Topology`. Second commit : les shaders de scene-check passent natifs | `NullDevice` : un dessin par entité, blocs aux offsets de la réflexion, set 1 refait quand la texture change ; scènes 0 px (lampes) ; scene-check 0 px (hérité puis natif) ; éditeurs (objets, terrain en couleur unie) ; sonde ; état appliqué comparé à celui de la façade (blend, culling) | ege ≈ 154 / 2 |
| **R4.3d** skybox (**fait**, §8.5) | ege 1 | skybox native, étape `BACKGROUND`, `LEQUAL` | scene-check (scène skybox) 0 px ; scènes 0 px | ege ≈ 148 / 2 (mesuré 158 / 2, caché 151 : la façade reste en repli) |
| **R4.3e** post-process (**fait**, §8.8) | ege 2 | silhouettes en `AHEAD` (pool, une cible par entité), effets en `OVERLAY`, shaders natifs ; plus de FBO de la façade ni de `suspend()` dans ege | `NullDevice` : passes, cibles, sets refaits au redimensionnement ; scene-check (contour) 0 px ; éditeurs : objet sélectionné (il faut une carte avec un objet posé, aucun sur la carte de démarrage : carte de test hors dépôt ou pose scriptée) | ege ≈ 94 / 2 (mesuré 93 / 2, caché 106) |
| **R4.3f** vues de débogage (**fait**, §8.6) | ege 1 | vignettes d'ombre (`NEAREST_CLAMP`, `debugDepth` natif) ; `ShapeRenderer` ; `EnginePhysics` et `ComponentPhysics` dessus | scene-check (scène de débogage) 0 px ; scènes 0 px | ege ≈ 81 / 2 (mesuré 145 / 2, caché 143 : l'estimation comptait des lots qui ne sont pas faits) ; `ResourceColored3DObject` 3 → 0 dans ege |
| **R4.3g** kit de labo (**fait**, §8.9) | ege 1 | `LabRenderer` et `LabView` sur l'API (§3.6), `labLit` / `labLine` natifs, lanceur du labo sur l'API | `ege/tools/lab-smoke.sh` (labos d'eFlora et d'eArchi) : captures avant / après à 0 px ; labo de dementia ouvert à l'exécution | ege ≈ 33 / 2 |
| **R4.3h** widget de scène, Vulkan (**fait**, §8.10) | ege 2, gale 1 + doc | `Ege3DSceneWidget` par le graphe ; `env.render` sans la pile de la façade hors du pont GL ; `scene-check.sh --backend vulkan` et ses tolérances par scène ; `CLAUDE.md` d'ege, faits ici | scene-check : GL 0 px, Vulkan (lavapipe, headless) dans les tolérances, 0 message de validation ; scènes 0 px ; éditeurs | ege ≈ 27 / 2 : `ViewPass` 8, rendu d'état à ewol ≈ 8, état des lanceurs de la façade ≈ 6, ponts GL ≈ 5 |
| **R4.3i** échantillons (selon Q-R4-5) | ege-sample 1–2, ege 1 | porter ce qui est gardé sur le graphe et en natif, supprimer le reste (dont la copie `mapFactory` et `toolbox/Maths.java`) ; un cliquet dans `ege-sample` | lancés un par un sous Xvfb, captures avant / après | `ege-sample` 80 → 0 |

**Les zéros d'ege** viennent après R4.3 : `ViewPass` côté façade et `currentTarget` avec R4.2 (ewol dessine sa fenêtre par l'API) ;
`TransformRender` et l'état des lanceurs de la façade avec R4.4 et R4.5 ; `glName` avec R4.4 et R4.5 (récepteurs sur le set 0) ; le
pont GL de `SceneView` avec R4.5 et R4.6.

**Ordre et parallélisme.**

```
R4.1 ──┐
R4.3a ─┴─ R4.3b ── R4.3c ─────────── R4.3h ── (R4.3i)
   │        └── R4.3f ──────────────┘
   └── R4.3d, R4.3e (après R4.1), R4.3g : en parallèle entre eux et de R4.3b / R4.3c, avant R4.3h
ewol R4.2 : en parallèle de tout R4.1 / R4.3 (autre dépôt)
eMapRender R4.4 : dès R4.3c (set 0, lumières, csm natif), en parallèle de R4.3d–h
```

- R4.1 et R4.3a sont indépendants (R4.3a n'utilise pas `MeshDraw`).
- R4.3b puis R4.3c, **en série** : tous deux se voient dans les images de dementia ; un écart doit pouvoir être attribué à un seul lot.
- R4.3d, R4.3e, R4.3g touchent des fichiers disjoints (skybox, post-process, labo) et sont invisibles des images de dementia :
  en parallèle, chacun dans son arbre de travail, rebasé sur `develop` avant de pousser ; R4.3f après R4.3b (tous deux dans
  `EngineShadow`).
- **Lot de mise en page d'ewol** (session ewol : modèle de mise en page unique, pixels logiques, outil de migration pour l'aval) : il
  touche le code des widgets de dementia et des éditeurs. R4.1 et R4.3 ne committent **rien** dans dementia ni dans les éditeurs
  (§3.10), donc ne le croisent pas ; leurs vérifications à l'exécution s'y font en lecture. Les lots qui commettent dans ces dépôts
  (R4.4 pour eMapRender n'en a pas besoin ; R4.5, R4.6) attendent que le lot de mise en page y soit fusionné, ou passent entre deux de
  ses commits, jamais en même temps.

## 5. Vérifications

### 5.1 Le filet d'ege : `scene-check`

Une application gale sans ewol (`SceneCheckApplication`, sources de test d'ege, comme `apicheck` dans gale) construit des scènes
déterministes, les dessine par `Environement` dans la fenêtre de la frame et les capture par `captureWindow` :

1. **matériaux et ombres** : sol et cubes texturés à matériaux (`ComponentRenderTexturedMaterialsStaticMesh`), un arbre à palette
   (`ComponentRenderMeshPalette`), une lampe, un soleil à 3 cascades, PCF 3×3 ;
2. **skybox** : la même scène sous un cube tourné ;
3. **post-process** : une entité à contour et une à teinte, qui se chevauchent ;
4. **débogage** : vignettes d'ombre, formes de physique, grille (`wireColor`).

`tools/scene-check.sh record|compare [SCÈNE…]` : sous GL (AWT, Xvfb, llvmpipe, comme `render-api-check.sh`), 0 px exigé, références en
PNG commises (Q-R4-4) ; `--backend vulkan` : headless, lavapipe, comparé à la référence GL avec une tolérance par scène mesurée en
R4.3h et écrite dans le script (MSAA de llvmpipe contre lavapipe, D24 contre D32F). Ses programmes sont ceux des échantillons, hérités
d'abord (même chemin que les appelants d'aujourd'hui), natifs à partir de R4.3c. Lancé sous `lourd -c`, sortie dans un fichier.

### 5.2 Le reste

- **dementia** : `tools/reference-images.sh compare` (6 scènes) avant et après chaque commit de comportement ; `village_day` et
  `night_fog` aussi sous `-Dgale.glDebug=true` + `MESA_DEBUG=1` pour les lots visibles (R4.3b, R4.3c).
- **gale** : `render-api-check.sh` et `gl-device-check.sh` quand gale change (R4.1).
- **`NullDevice`** : chaque lot ajoute ses tests sans écran dans `mvn test` (gale headless, comme `TestEngineShadowPass`, `ViewPassTest`,
  `WireframeRendererTest`). Ils exigent les sorties des shaders natifs : `-Dexec.skip=true` sur un `target` propre les fait échouer
  (comme `SkyRendererTest` de dementia).
- **Cliquets** : le plafond baisse dans le commit qui retire les usages ; le troisième compteur (imports `gale.backend3d`, API
  d'uniforms par nom de `ResourceProgram`, `ResourceColored3DObject`) entre dans le `FacadeRatchetTest` d'ege et de loader3d en R4.1 /
  R4.3a, avec ses valeurs mesurées.

## 6. Risques

- **Parité des pixels avec la façade.** (1) La conversion ZO ne garde la profondeur fenêtre qu'à quelques bits près : une égalité de
  profondeur peut se trancher autrement (40 px d'un niveau de gris au fil de fer du pilote 4) ; peu probable entre géométries
  distinctes, regardé à chaque lot. (2) L'état du pipeline doit égaler ce que la façade applique (blend `ALPHA` laissé par ewol,
  culling, masques) : vérifié par composant en R4.3c. (3) Le sampler d'un set doit reprendre les paramètres de la texture
  (`samplerDesc()`), sinon filtrage différent. (4) Le portage natif garde l'arithmétique (`glslc -O0`, SPIRV-Cross ; ciel et brouillard
  à 0 px), pas une matrice pré-multipliée sur le CPU. (5) Ne pas réordonner les composants (§3.4).
- **Performance.** Le chemin de l'API retire environ 100 appels d'uniforms par entité réceptrice (8 lumières × 7, 12 matrices et
  12 textures d'ombre, 3 matrices) au profit d'une copie du `Draw` (≤ 1 Ko, réutilisée si `version()` ne change pas) et d'un set 0 lié
  une fois par vue : gain attendu sur le CPU, à mesurer sur `village_day` (temps d'enregistrement de la vue avant / après). Les
  restitutions intermédiaires (§3.8) coûtent peu. Sous Vulkan, les pipelines naissent au premier dessin (à-coup) : le cache disque de
  gale les garde d'un lancement à l'autre. L'anneau grandit avec le nombre d'entités (≈ 1 Ko chacune par frame).
- **Portage des shaders.** 12 des 16 textures d'un étage partent au set 0 : au plus 4 au set 1 (un récepteur hérité en a 13 dans son
  set 1, permis sur GL seulement) ; `depthPass` touche exactement les 128 o de push constants ; `struct Light` doit avoir la même
  disposition std140 partout (80 o) ; deux `csm.glsl` vivent ensemble un temps ; le build d'ege exigera `glslc` et `spirv-cross` dès
  R4.3b (comme dementia ; `init-maven-repo.sh` sur une machine sans eux : `-Dexec.skip=true`, sans sorties natives).
- **Couplage avec ewol.** La passe de vue sous GL dépend du framebuffer qu'ewol lie (`currentTarget`) et de l'état qu'il laisse (pile de
  matrices, blend) jusqu'à R4.2. Le lot de mise en page passe les widgets en **pixels logiques** : le rectangle d'une vue
  (`getSize()` dans `Ege3DSceneWidget`, `GameSceneWidget`, `LabView`) doit rester en pixels du framebuffer pour le viewport et le scissor
  de la `ViewPass` ; à vérifier avec une échelle d'interface ≠ 1 dès que ce lot est fusionné, et à dire à la session ewol. ewol n'a pas
  de cliquet de façade (≈ 104 usages) : à ajouter avec R4.2.
- **Couverture.** Les éditeurs, les labos et les échantillons sont hors images : vérifiés à l'exécution, à la main ou par scripts ; le
  contour d'une sélection demande une carte avec un objet. `scene-check` ne couvre qu'ege.
- **Surcharges dépréciées oubliées.** Elles vivent jusqu'aux lots R4.4–R4.6 ; le troisième compteur et les avertissements de
  dépréciation les rendent visibles, et la suppression de la façade (fin de R4) les fait tomber d'un coup.

## 7. Questions

| # | Question | Options (recommandation d'abord) |
|---|---|---|
| Q-R4-1 | Où vit le graphe de passes ? | **(a) dans ege** (`ege.render.ScenePasses`) : seules les scènes 3D en ont besoin, dementia s'en sert par ege, ewol n'a qu'une passe de fenêtre, et gale n'a pas de passe de vue (leçon (1) du pilote 4) ; le déplacer plus tard est mécanique. (b) dans gale (`gale.render.graph`), réutilisable par ewol et d'autres : prématuré. |
| Q-R4-2 | Convention de profondeur côté CPU ? | **(a) un seul point de conversion** (`ClipSpace.zeroToOne` à l'écriture du set 0 et des lanceurs de l'API) ; etk, caméra, picking, cascades, récepteurs et brouillard restent en [-1, 1] : aucun shader ne change pour la profondeur, et Vulkan reçoit du [0, 1] (§3.7). (b) des projections ZO dans etk (`createMatrixPerspectiveZO`, `OrthoZO`) adoptées partout, picking, cascades, 7 récepteurs et brouillard ensemble : utile seulement pour le Z inversé, plus tard. |
| Q-R4-3 | Qui fait le `PipelineState` et le set 1 d'un matériau ? | **(a) loader3d décrit (`MeshDraw`, `MaterialDesc`), ege construit pipeline et set 1** : il connaît le programme, la disposition de son set 1 et l'état de la passe ; loader3d reste sans programme. Écart avec la ligne R4.1 du plan, qui sera corrigée. (b) loader3d les construit, le programme et l'état lui étant donnés par l'appelant : loader3d prend une dépendance aux shaders pour rien. |
| Q-R4-4 | Un filet d'images propre à ege ? | **(a) `ege/tools/scene-check.sh` et 4 références PNG commises dans ege** : les images de dementia ne voient ni skybox, ni post-process, ni matériaux texturés, ni débogage ; c'est aussi le premier dessin d'ege sous Vulkan. (b) captures avant / après dans `target/` seulement, refaites par chaque lot : plus léger, sans filet durable ni comparaison GL / Vulkan suivie. (c) rien : images de dementia et vérifications à la main. |
| Q-R4-5 | Les échantillons d'ege (`ege-sample`, hors du build racine : 80 appels de façade sans cliquet, 16 shaders hérités, dont `mapFactory`, une ancienne copie de l'éditeur) ? | **(a) supprimer `mapFactory` (et `toolbox/Maths.java`, qu'il est seul à utiliser), porter les autres dans un lot final R4.3i** (mécanique, environ une journée), vérifiés à l'exécution. (b) tout supprimer, `scene-check` couvrant leurs cas. (c) tout porter, `mapFactory` compris. |

**Décisions de l'utilisateur (2026-12-04) : les cinq recommandations.** Q-R4-1 (a) le graphe de passes dans ege ; Q-R4-2 (a) un seul
point de conversion vers [0, 1] ; Q-R4-3 (a) loader3d décrit, ege construit pipeline et set 1 (la ligne R4.1 de `RENDER_BACKENDS.md`
se lit ainsi) ; Q-R4-4 (a) `ege/tools/scene-check.sh` et ses références commises dans ege ; Q-R4-5 (a) supprimer `mapFactory` et
`toolbox/Maths.java`, porter les autres échantillons en R4.3i.

## 8. Faits

### 8.1 R4.1 : maillages et matériaux (2026-12-04, fait)

Commits : gale `e962e42` (`drawInfo()`, `samplerDesc()`), loader3d `ef052f8` (maillages et matériaux) et `43afddf` (troisième compteur, `CLAUDE.md`), puis, après revue, loader3d `b02a2fa`, `b073b87`, `8d3de81`, `2bd3e01`, `be88b60`, `e64eb49`, `5fe96ea`, `b1ee10d` (voir « Corrections de revue » plus bas). Aucun changement dans ege, dementia, eMapRender, les éditeurs.

- **gale** : `ResourceVirtualArrayObject.drawInfo()` rend un `DrawInfo(streams, indices, count, indexed)` : les 4 tampons de flux par emplacement (`null` = flux absent, à ne pas lier), le tampon d'index, et le compte **de la dernière mise à jour** (index, ou sommets sans index), pas celui des données posées depuis : un maillage refait dans la frame garde le compte de ses tampons jusqu'à sa mise à jour suivante. `null` avant le premier envoi et après `release()`. `ResourceTexture2.samplerDesc()` est publique.
- **loader3d** : `MeshDraw` et `IndexRange` (`resources`), `MaterialDesc` (`model`), `ResourceStaticMesh.drawInfo()`, `Material.describe()`, `MaterialBase.getVersion()` (un tampon global, voir « Corrections de revue » ; un pas par setter, les setters de texture et de topologie aussi). `Topology` remplace `RenderMode` partout dans l'API ; `Material.setRenderMode` / `getRenderMode` / `getRenderModeOpenGl` n'ont plus de `RenderMode` (aucun appelant dans les dépôts). `Material.draw` et `MaterialGlId` supprimés.
- **Écarts avec le texte de la conception** (cinq, tous comptés ici). (1) **Couches** : l'unité d'un `IndexRange` est celle du dessin (corrigé après revue) : **sommets des flux** `(début, fin - début)` pour un maillage dessiné par compte de sommets (les faces d'une couche sont consécutives, `generateVBO`), **index** du tampon d'index pour un maillage indexé (il a des faces de palette ; son tampon ne tient qu'elles) : sa seule couche est `"palette"`, `(0, nombre d'index)`, et ses couches ordinaires, sans index, ne sont pas listées. Aucun appelant ne dessine par couche (`render(String)`, déprécié, n'est appelé que par un test). L'ancien `render(mode, start, stop)` passait `stop` comme compte, ce qui ne dessinait pas la couche. (2) **Table de conversion** : `ResourceStaticMesh.topologyOf` suit la conception (`LINE_STRIP` et `LINE_LOOP` en `LINES`, `QUAD`, `QUAD_STRIP`, `POLYGON`, `TRIANGLE_STRIP` et `TRIANGLE_FAN` en `TRIANGLES`) ; un maillage garde pourtant `TRIANGLE_STRIP` / `TRIANGLE_FAN` / `LINE_STRIP` s'il les reçoit par `setTopology` (ce sont des `Topology`), seul `Material` les ramène à `TRIANGLES` / `LINES`. **Conséquence** : un futur `setMode(LINE_LOOP)` ou `setMode(TRIANGLE_STRIP)` dessinerait désormais comme une liste de lignes ou de triangles, sans fermer la boucle ni chaîner la bande (`Material` ne garde pas les bandes : `ResourceMesh` teste `== Topology.TRIANGLES` à plusieurs endroits et `generateVBO` y règle le nombre d'index par face, ce n'est pas trivial) ; aucun appelant n'en pose aujourd'hui. (3) **Méthodes de `Material` retirées ou changées** : `Material.draw` et `MaterialGlId` supprimés (code mort, §2.2), `setRenderMode` / `getRenderMode` / `getRenderModeOpenGl` sans `RenderMode` (aucun appelant dans les dépôts). (4) **Nouveau défaut** : `TRIANGLES` à la place de `QUAD_STRIP` (paragraphe suivant). (5) **Cliquet** : le troisième compteur passe de 21 à 4 contre « 17 → ≈ 3 » estimé ; après revue il compte autrement et vaut **14** (paragraphe « Cliquet »).
- **Défaut `QUAD_STRIP`** : devenu `TRIANGLES` (`ResourceMesh.clearData` fait `resetTopology()`), avec un avertissement unique au premier dessin d'un maillage dont personne n'a posé la topologie. Vérifié : tout maillage dessiné la pose (Emf, Obj, `udateDataRegion` et `udateDataColorRegion` de la carte de hauteur, appelés après chaque `clearData()` de `TerrainMeshBuilder` et des deux `Ground`, les `create(..., mode)` d'ege) ; les éditeurs ne changent donc pas à l'exécution (pas lancés : aucune topologie, aucun matériau ni facteur qu'ils dessinent ne change, `getMode()` rend les mêmes `LINE` / `TRIANGLE`).
- **`loadToVAO()` / `loadAgainToVAO()`** : aucun appelant hors du test de gale ; tous les envois passent par `flush()` (gestionnaire de ressources, début de la frame suivante, avant les dessins), ce que veut la règle d'envoi. `drawInfo()` n'envoie rien.
- **Cliquet** : troisième compteur dans `FacadeRatchetTest` de **loader3d** (par module, comme le premier ; celui d'ege viendra en R4.3a) : imports de `gale.backend3d` (statiques ou non, sauf `OpenGL.RenderMode`), **chaque usage** de l'identifiant `RenderMode` dans le code (et non son import : un fichier qui l'importe une fois et l'emploie dix fois vaut dix), `ResourceColored3DObject`, et les `uniform*`, `setTexture*`, `getUniform`, `checkIdValidity` d'un programme : tous dans un fichier qui nomme un `ResourceProgram`, ceux appelés sur un getter de programme (`x.getProgram().uniformFloat(...)`) dans les autres. Limite documentée : le compteur ne résout pas les types, un programme atteint par un getter qui n'a pas son nom, dans un fichier qui ne nomme jamais la classe, n'est pas vu. **21 avant** (9 imports + 12 appels, tous dans `Material.draw` et `MaterialGlId`, compté par import), **4 après** avec ce premier mode de compte (l'import de `OpenGL.RenderMode` des quatre classes qui gardent une surcharge dépréciée), contre « 17 → ≈ 3 » estimé ; **14 avec le compte par usage** de la revue (11 dans `ResourceStaticMesh`, 1 dans chacune des trois sous-classes de création), plafond posé à 14. `OpenGL.` 0 et `GlInterop.` 0 inchangés.
- **Tests** : gale `ResourceDeviceObjectsTest` (+3 : `drawInfo` avec et sans index, mise à jour, après `release` ; `samplerDesc`) ; loader3d `MeshDrawTest` (8 : tampons vivants et partagés avec le tableau, disposition, flux absents, comptes, index `UINT32`, couches, maillage refait gardant ses tampons jusqu'à la mise à jour et aucun envoi par `drawInfo`, maillage rendu, défaut, table de conversion, surcharges dépréciées), `MaterialDescTest` (4), `FacadeRatchetTest` (+1). Suite de loader3d : 42 tests verts avant la revue, **51** après (`MeshDrawTest` 12, `MaterialDescTest` 6, `FacadeRatchetTest` 8).
- **Corrections de revue** (loader3d, 2026-12-04). (a) **Un `MeshDraw` est cohérent** (`b02a2fa`) : le maillage copie sa topologie et ses couches quand il demande l'envoi (`sendVertexArray()`, par où passent tous les `flush()` / `flushVBO()` des classes de maillage) et les donne à `drawInfo()` quand sa propre mise à jour (un niveau après celle du tableau de sommets) a vu les tampons partir : un maillage refait dans la frame décrit ses tampons, compte, topologie et couches, jusqu'à sa mise à jour suivante (`MeshDrawTest` vérifie la fenêtre entre `generateVBO()` et la mise à jour). (b) **Couches en unité du dessin** (`b073b87`, écart (1) ci-dessus ; test : couches ordinaires avant une couche de palette). (c) **`ResourceListTexturedMesh`** (`8d3de81`) garde **un seul tableau de sommets dynamique** et le remplit à nouveau, au lieu d'en refaire un à chaque `flush()` : plus de frame sans dessin (chunks de `ComponentDynamicMeshsVoxelMap`) ni de fuite de 4 tampons par reconstruction (test sur `NullDevice` : deux reconstructions, nombre d'objets vivants stable, `drawInfo()` jamais nul). (d) **`MaterialBase.version` est un tampon global** (`2bd3e01`) : un `AtomicLong` partagé donne la valeur suivante à la construction et à chaque changement ; elle ne fait que croître et deux matériaux n'en partagent jamais une, de sorte qu'un cache par nom de couche et `version()` ne prend pas pour la couche vue le `new Material()` que `TerrainMeshBuilder` remet après chaque `clearData()` (elle valait 0 partout). À comparer par égalité seulement. (e) **Cliquet** (`be88b60`) : voir « Cliquet ». (f) **Avertissement du défaut** (`e64eb49`) : testé, une fois, au premier dessin d'un maillage dont personne n'a posé la topologie. (g) **Détails** (`5fe96ea`, `b1ee10d`) : variables finales, espace en fin de ligne, import de `Vector2i`, arguments d'`assertEquals` ; `CLAUDE.md` de loader3d dit qu'une bande donnée à un matériau dessine comme une liste.
- **Compilation** de l'aval sans les modifier (copies de travail dans le scratch, `-o compile -Dexec.skip=true`) : ege, eMapRender, ephysics-skeleton, eMapFactory, eMapFactoryZeroK, dementia, tous verts.
- **Images** : les 6 scènes à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`), avant et **après les corrections de revue** (loader3d installé, `PASS` six fois), contre la base locale de develop du 2026-12-04 (`ref-baseline-layout`, hors dépôt) : les références commises de dementia diffèrent de develop de 2 000 à 15 000 px par scène depuis le lot de mise en page d'ewol (texte de l'interface, menu ; la 3D est identique), et n'ont pas été réenregistrées sans l'accord de l'utilisateur. `scene-check compare` d'ege (HEAD `031add5`, copie du scratch) après les corrections : 4 scènes à 0 px.
- **Pour R4.3c** : ege lit `drawInfo()` à chaque dessin (jamais gardé), lie `streams()` aux emplacements non nuls, dessine indexé si `indices() != null` (`count()` est alors un nombre d'index), construit le `PipelineState` avec `topology()` et `VertexLayout.SEPARATE_STREAMS`, et le set 1 depuis `Material.describe()` en comparant `version()` et l'identité de `texture().getTexture()`.

### 8.2 R4.3a : la base d'ege (2026-12-04, fait)

Commits ege : `e8b9231` (base : graphe, `SceneView`, `ViewSet0`, `DrawBinder`, troisième compteur, tests, `CLAUDE.md`) et `9ea7f6e` (`scene-check` et ses références). Aucun changement dans gale, loader3d, dementia, les éditeurs, ewol.

- **Classes** (`ege/src/main/org/atriasoft/ege/render/`) : `SceneView`, `Phase`, `Step`, `TargetSize`, `TargetSpec`, `ScenePass`, `PassContext`, `TargetPool`, `ScenePasses` (et son `Builder`), `ViewSet0`, `SetCache`, `DrawBinder` ; `ViewPass.current()` (un `ThreadLocal`, posé à l'ouverture, retiré à la fermeture). `Engine.declare(builder)` (défaut : `render` comme un pas hérité, `declareLegacy`), surchargé par `EngineSkybox` (BACKGROUND), `EngineRender` (OPAQUE), `EnginePostProcess` et `EnginePhysics` (OVERLAY), `EngineShadow` (une passe AHEAD `shadow.ahead` plus son pas BACKGROUND). `Environement.passes()` construit le graphe à la demande et le refait quand la liste des moteurs change ; `renderShadowMaps` délègue à `renderAhead`.
- **Aucun pixel ne change** : les 6 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`) contre la même base locale que R4.1 (`ref-baseline-layout`, jamais réenregistrée) ; les 4 scènes de `scene-check` à **0 px, deux fois de suite**, contre des références enregistrées **avant** la base (le code d'avant, nouveaux fichiers mis de côté), deux dessins égaux.
- **Cliquet** (`FacadeRatchetTest` d'ege) : `OpenGL.` **166 → 166**, `GlInterop.` **2 → 2** (aucun nouvel usage de la façade), troisième compteur **115** (49 imports de `gale.backend3d`, 63 appels de l'API par nom de `ResourceProgram`, 3 usages de `ResourceColored3DObject` ; absent avant). Le compteur d'ege ne compte pas `getUniform` (47 appels, qui partent avec les appels par nom) ni `setTexture2D*` ; celui de loader3d les compte. Le plafond de 115 descend avec R4.3b à R4.3g.
- **Écarts avec la conception.** (1) `renderAhead` et `renderView` prennent le périphérique et la frame (`Frame` n'a pas d'accesseur du périphérique) et le delta en millisecondes (les moteurs hérités le prennent), avec des surcharges qui lisent `Gale.getContext()`. (2) `SceneView.legacy(nom, caméra)` n'a ni projection ni viewport (les moteurs lisent la pile de matrices de la façade) ; `ViewSet0.write` refuse une telle vue ; `SceneView.fromFacade` est reportée en R4.3c, avec la première passe qui l'écrit. (3) Pas de surcharge `env.render(delta, SceneView, vue)` : elle imposerait de pousser la projection dans la façade, soit un nouvel usage de `OpenGL.`. (4) `renderView` n'appelle pas `handToFacade` : aucun pas d'ege ne dessine par l'API en R4.3a, sauf le fil de fer des éditeurs (`ComponentRenderMeshWireframe`, pilote 4), qui dessine déjà par l'API, dans le pas OPAQUE (par `EngineRender`), dans la passe de la vue ; la façade reprend son état au dessin suivant (le suiveur de gale) ou à la fermeture de la passe, comme avant. (5) ~~Les passes AFTER s'exécutent à la fin de `renderView`~~ : corrigé en revue, `renderView` s'arrête aux pas et `renderAfter` lance les AFTER (voir les corrections de revue). (6) ~~`ViewPass.current()` rend la dernière passe ouverte~~ : corrigé en revue, c'est une pile par fil (voir les corrections de revue).
- **`scene-check`** : `ege/tools/scene-check.sh record|compare [SCENE...]`, 4 scènes (`materials`, `skybox`, `postprocess`, `debug`) dans une application gale sans ewol, Xvfb propre et llvmpipe, capture de la fenêtre en PNG, `compare -metric AE` à 0 px ; `record` dessine deux fois et refuse deux images différentes. Fenêtres de 640x360 (960x540 pour `debug`). `ComponentPhysics.renderDebug` est vide aujourd'hui : la scène `debug` couvre les vignettes de profondeur, la grille et une ligne du dessinateur de débogage, pas des formes physiques. Les images, de 150 à 340 Ko, sont dans `ege/tools/scene-check/`.
- **Tests** (périphérique nul) : `ScenePassesTest` (13 : ordre des phases et des pas, passes non voulues, refus à la construction, tailles et générations, cibles par vue et rendues après 16 frames absentes, changement de périphérique, `release` par `destroyLater`), `ViewSet0Test` (7 : décalages du bloc, profondeur [0, 1] de la projection et [-1, 1] des matrices de lumière, cartes factices, set refait quand une carte change), `DrawBinderTest` (6 : réflexion native et héritée), `EnvironementPassesTest` (3), `ViewPassTest` (+3), `FacadeRatchetTest` (+1). Suite d'ege : 198 tests verts.
- **Aval** : ege installé ; eMapRender, eMapFactory, eMapFactoryZeroK et dementia compilent sans modification (`-o compile -Dexec.skip=true`).
- **Corrections de revue** (ege, 2026-12-04, `ab8fdcd` à `b2951f6`). Les tests d'ege passent de 198 à **210**, verts ; ege installé ; l'aval compile ; les 6 scènes de dementia à **0 px** contre la même base locale ; les 4 scènes de `scene-check` à **0 px, deux fois de suite**.
  1. **Un engine appelé directement** (`0e18f9d`) : `EngineRender` et `EnginePostProcess` lisent `Environement.getViewPass()`, qui ne rendait que la passe donnée à `render` ; il retombe sur `ViewPass.current()` (l'`InsetRenderer` de dementia appelle les engines dans sa passe). Test : l'engine appelé dans une passe ouverte, puis après sa fermeture.
  2. **Enregistrement après `begin()`** (`69b997f`) : une passe dont `begin()` jette n'est plus enregistrée ; `current()` ne rend jamais une passe fermée ni une passe d'une frame antérieure que personne n'a fermée (celle du contexte de fenêtre fait foi quand il dessine le même périphérique ; sinon l'ouverture d'une passe d'une autre frame oublie les plus anciennes). Tests : `begin()` qui jette, passe oubliée par la frame d'avant (périphérique nul, puis contexte headless sur trois frames).
  3. **Passes imbriquées** : une pile par fil (le choix simple et sûr : la passe extérieure revient à la fermeture de l'intérieure, une passe fermée dans le désordre ne revient pas). Écrit dans `EnvironementPassesTest` (l'intérieure fermée, `env.render` retrouve l'extérieure) et dans la javadoc.
  4. **`renderAfter`** (`1aac182`) : `renderView` s'arrête aux pas, `ScenePasses.renderAfter` et `Environement.renderAfter(delta, caméra, passe)` lancent les AFTER ; §3.1 et la javadoc le disent. Aucun consommateur ne déclare d'AFTER (grep de `Phase.AFTER` et de `builder.after(` dans ege, dementia, eMapRender, eFlora, eArchi et les éditeurs : aucun). **Pour R4.5** (dementia : `GameSceneWidget`, `LabView`, l'`InsetRenderer`) **et R4.6** (`Ege3DSceneWidget.onDraw`, `ApplScene` des deux éditeurs) : celui qui possède la vue appelle `env.renderAfter(...)` après ses propres dessins (`onDrawScene`, combat, obstacles), avant de fermer la passe ; rien à changer tant qu'aucune passe AFTER n'existe.
  5. **`ViewSet0.prepare`** (`97fc97a`) : le dummy est gardé après la fermeture de sa passe d'effacement ; dans une passe, `prepare` jette, la cible est rendue et rien n'est gardé ; l'appel suivant, hors passe, la refait et l'efface. Test.
  6. **`Environement.release()`** (`544d5c4`) : appelé par `Ege3DSceneWidget.destroy()` et `LabView.release()` (ege seulement ; ni dementia ni les éditeurs). **Cibles fixes par vue** (`24cb3f2`) : le plus petit choix sûr est de ne pas les multiplier par vue (douze cartes de 1024² de plus par inset) mais d'exiger l'appariement : `ScenePasses` jette une `IllegalStateException` quand un `renderAhead` d'une autre vue arrive dans la même frame avant le `renderView` de la première (les cartes des engines sont un seul jeu, `EngineShadow` retient une caméra). Une vue sans `renderAhead` (un inset qui dessine ses cartes dans sa vue) n'en fait pas partie ; les appelants actuels (`Ege3DSceneWidget`, `GameSceneWidget`, `LabView`) appellent `renderShadowMaps("default")` puis `render` de la même caméra : aucun ne change. Aucune passe d'ege n'écrit encore de cible dans le pool (les cartes restent dans `ShadowMapResources`) : si R4.3b les y met en `Fixed`, un inset qui veut ses propres cartes devra les avoir `OfView`, ou un jeu par vue.
  7. **Cliquet d'ege** (`c9531d8`) : le motif est celui de loader3d (`uniform*`, `setTexture*` avec `setTexture1` et `setTexture2D*`, `getUniform`, `checkIdValidity`, `\s*(`, dans les fichiers qui nomment un `ResourceProgram`, sur un getter de programme dans les autres) ; l'import `import\s+(?:static\s+)?` est gardé. **Troisième compteur : 115 avant, 161 après** (49 imports de `gale.backend3d`, 3 `ResourceColored3DObject`, 109 appels par nom au lieu de 63) ; le chiffre de R4.3a était sous-évalué. `OpenGL.` 166 et `GlInterop.` 2 inchangés. Le plafond de 161 descend avec R4.3b à R4.3g.
  8. **Couverture de `scene-check`** : la scène `debug` dessine aussi une tour en fil de fer (`ComponentRenderMeshWireframe` : l'API dans la passe de la vue, entre les dessins de la façade), `ab8fdcd` ; sa référence seule est réenregistrée (`record debug`, deux dessins égaux) **avant** les corrections de code, depuis le code revu, dans son propre commit ; les trois autres références ne bougent pas. `scene-check.sh` lit `GL_RENDERER` dans le journal de chaque scène (`031add5`) et échoue si ce n'est pas llvmpipe.
  Détails : le `dropAbsent` du pool garde les cibles d'une vue vue à la frame n jusqu'à n + 16 (16 frames absentes) et les rend à la suivante, le code et la javadoc le disent (`254d8ca`, avec la clé d'une cible fixe `a@v` qui ne peut plus prendre celle de la vue `v` pour `a`, ni l'inverse : clé = nom et vue) ; `DrawBinder` refuse par son nom un programme natif dont le set 0 n'est pas `ViewScene.set0()` (`83dfa30`) ; `EnvironementPassesTest` note l'ordre réel des appels de `render` par des espions sur les engines d'ege (`6c8642e`).
- **Pour R4.3b et suivants** : un moteur passe à l'API en remplaçant son `declare` (un pas qui écrit par `DrawBinder` et dessine dans `ctx.viewPass()`), sans toucher au graphe ; la première passe qui dessine par l'API appelle `ViewSet0.prepare` hors de toute passe, puis `write(SceneView, Shadows)` et `bind`.

### 8.3 R4.3b : les lanceurs d'ombre d'ege sur l'API (2026-12-04, fait)

Commit ege : `519d931` (un seul : le code, les tests, le `pom`, `CLAUDE.md`, le cliquet). Aucun changement dans gale (hors ce texte), loader3d, dementia, eMapRender, les éditeurs.

- **Lanceurs trouvés** (lecture seule) et leur sort. **Passent à l'API** : les maillages des entités d'ege (`ComponentStaticMesh` et `ComponentMesh` avec une position, filtre `setMeshCasterFilter` inchangé), par `ResourceStaticMesh.drawInfo()` : les lampes de dementia (entités à maillage), les arbres et cubes de `scene-check`. **Restent sur la façade** (`ShadowCaster.renderShadowDepth()`) : `TreeShadowCaster` et `ObstacleShadowCaster` de dementia (`backend3d.VertexArray` et `ResourceVirtualArrayObject.render`, R4.5), `ComponentTerrainGeometry` d'eMapRender (`MapScene.setTerrainCastsShadow`, R4.4 ; les éditeurs n'ont aucun `ShadowCaster` à eux, ils l'atteignent par `MapScene`), `LabRenderer.castShadows` d'ege (R4.3g). Une passe où il y en a mêle les deux.
- **Ce qui est fait** : `shadow/depthPassNative.vert/.frag` (`#version 450`, push constants `in_lightSpaceMatrix` + `in_matrixTransformation` = 128 o, produit dans l'ordre de l'ancien shader) ; `ShadowDepthDrawer` (programme et pipelines par couple disposition de sommets / topologie, `DepthBias(1, 1, 0)`, sans culling, `LESS` avec écriture, sans couleur, refaits sur un autre périphérique) et `ShadowDepthDraw` (ce que reçoit un lanceur pour une cascade : `draw(transform, MeshDraw)` ou `draw(transform, layout, flux, index, type, compte, topologie)`) ; `ShadowCaster` à double contrat (`drawsThroughRenderApi()` + `renderShadowDepth(ShadowDepthDraw)`, l'interface reste fonctionnelle : les lambdas et références de dementia, d'eMapRender et du labo compilent) ; `ShadowMapResources` prend sa cible du pool (`attach`) ; `EngineShadow` déclare une passe `shadow.ahead` dont `writes()` donne les cibles fixes `shadowMap.<corps>.<cascade>` (DEPTH24, résolution de `ShadowConfig`, `STORE`) et les fait aussi à l'appel direct (`renderMaps`, vue sans `renderAhead`) ; `TargetPool` gagne `drop(nom)`, dit une taille refusée une seule fois et rend ce qui reste d'une cible dont le redimensionnement a échoué. Le `pom` d'ege a les exécutions `shader-check` et `shader-build` (`glslc`, `spirv-cross`).
- **Ordre dans une passe** : lanceurs de l'API (maillages d'entités, puis `ShadowCaster` de l'API), puis, seulement s'il y en a, état de la façade (test de profondeur, `polygonOffset(1, 1)`, programme `depthPass` hérité avec la matrice en [-1, 1]) et lanceurs de la façade. La matrice lumière des récepteurs (`getLightSpaceMatrix`, set 0, cascades) reste en [-1, 1] ; seule celle poussée aux lanceurs de l'API passe par `ClipSpace.zeroToOne`.
- **Écarts avec la conception** (six). (1) **Deux programmes** : le `depthPass` hérité reste pour les lanceurs de la façade (dementia, eMapRender, labo : il ne peut pas être natif), le natif est `depthPassNative` ; l'héritée part avec le dernier lanceur de la façade. (2) **Une seule passe `shadow.ahead`** (pas `shadow.c.k`), à `writes()` dynamique (corps actifs × cascades, résolution du moment). (3) **Le moteur fait lui-même ses cibles** dans le pool de `Environement.passes()` (idempotent avec celui de `renderAhead`) : le chemin de l'inset et les tests n'ont pas de `renderAhead`. (4) **État de la façade posé seulement quand un lanceur de la façade vient**, après ceux de l'API (la conception disait « d'abord ceux de l'API », sans dire quand l'état se pose) : une passe sans lanceur de la façade ne touche pas la façade. (5) **Cliquet** : `OpenGL.` 166 → **165**, `GlInterop.` **2** inchangé, caché 161 → **160** (la ligne du plan disait ≈ 161 / 2). (6) **Pas de `renderMeshDepth` par `Runnable`** : `MeshPositionPair` porte le `ResourceStaticMesh`.
- **Parité des pixels.** Les 6 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, base locale `ref-baseline-layout`, jamais réenregistrée ; dementia du checkout, ege installé), `village_day` et `night_fog` aussi sous `-Dgale.debug=true` (le script n'a pas d'option : `JAVA_TOOL_OPTIONS`), et les 4 scènes de `scene-check` à 0 px, avant et après les derniers changements. **Ces scènes sont peu sensibles** : sans les maillages d'entités dans les cartes, seule `range` change, de 16 px ; sans biais (`DepthBias.NONE`), moins d'un pixel (le compte d'ImageMagick est fractionnaire). Mesure donc plus fine, dans le scratch (une application de `scene-check` qui lit les trois cartes de la scène `materials`, 1024², par `glGetTexImage`, avant / après sur le même commit moins le changement) :
  - **Biais** : `DepthBias(1, 1, 0)` et `glPolygonOffset(1, 1)` donnent le **même décalage** sur llvmpipe (4683 unités sur un sol plat, des deux côtés, les mêmes histogrammes) : unités et pente justes, ni échange constante / pente ni effet du clip-control.
  - **Lanceurs de la façade après ceux de l'API** : là où ils sont les plus proches, les texels sont **identiques au bit** à l'ancien dessin (54 912, 25 781 et 4 041 texels sur les trois cascades) : le clip-control et la restitution rendent bien l'état de la façade.
  - **Lanceurs de l'API** : les cartes **ne sont pas identiques au bit** à l'ancien dessin de la façade : 418 463, 95 572 et 66 106 texels sur 1 048 576 diffèrent, de **un seul niveau** des 24 bits (+1 pour 87 %, −1 pour 12 %, ±2 à ±5 pour moins de 1 %). Cause : la matrice est convertie avant le produit (`z' = (z + w) / 2`, arrondis autres) et les triangles coupés par le frustum de la lumière sont découpés en [0, w] au lieu de [-w, w] (les sommets créés par le découpage portent l'écart à tout le triangle). Faire la conversion dans le shader (`clip.z = (clip.z + clip.w) * 0.5` après le produit, l'ordre de l'ancien shader) rend la carte sans découpage (cascade 2) identique au bit mais laisse les deux autres au même écart : écarté, il ne change aucune image et s'éloigne du texte de §3.7. Un récepteur compare à `z * 0.5 + 0.5 - biais` (biais de 0,0002 au moins, de l'ordre de 3 000 unités) : un niveau de 6e-8 n'a pas changé un pixel. À savoir : **ne pas comparer une carte d'API à une carte de la façade au bit**.
- **Restitutions** (sonde locale sur `GlStateCache.handBackCount()`, non commise, copie de dementia dans le scratch) par frame, avant → après : `village_day` **1 → 4**, `night_fog` **2 → 5**, `night_fog_msaa` 2 → 5, `range` et `range_impacts` **6 → 9**, `menu` aucune ; +3 = une par cascade, comme prévu (§3.8) ; elles reviennent à 0 avec R4.4 et R4.5.
- **Tests** : `TestEngineShadowPass` +1 (le maillage d'une entité et un lanceur de l'API à disposition entrelacée, lignes, enregistrés dans chaque cascade avant le lanceur de la façade ; pipelines : un par couple disposition / topologie, partagés par les cascades, biais, culling, profondeur, mélange, un seul attribut ; push constants octet par octet : matrice lumière en [0, 1] puis transformation ; la matrice des récepteurs reste en [-1, 1]), `ScenePassesTest` +2 (`drop`, taille refusée), `FacadeRatchetTest` 165 / 2 / 160. Suite d'ege : **213 tests** verts (210 avant). `-o compile -Dexec.skip=true` d'eMapRender, eMapFactory, eMapFactoryZeroK et dementia : verts, sans les modifier ; ege installé.
- **Corrections de revue** (ege, 2026-12-04). (a) **Outils de shaders** : `CLAUDE.md` et `README.md` racine nomment ege ; un jar d'ege sans shaders natifs (`-Dexec.skip=true`) n'a pas `depthPassNative` : `ShadowDepthDrawer` le dit une fois (avertissement), les maillages des entités retombent sur la façade comme avant R4.3b (périphérique OpenGL seulement ; `ShadowMapResources.renderMeshDepth`), les `ShadowCaster` de l'API ne dessinent rien. (b) **Un pipeline refusé** n'invalide plus tout le dessinateur : l'échec est retenu par couple disposition / topologie (une erreur chacun), seuls ses lanceurs sont sautés. (c) **Le moteur ne reconstruit plus le graphe** en pleine frame : `Environement.currentPasses()` donne les passes telles qu'elles sont ; sans passes construites, pas d'ombre et un avertissement. (d) **±1 niveau** : le volume de découpe est identique (`z' = (z + w) / 2` est linéaire : les plans de [-w, w] et de [0, w] découpent le même espace), seul l'arrondi des sommets créés par un découpage diffère ; aucun lanceur ne peut être perdu. (e) **Cibles fixes** : quand le nombre de cascades baisse, les cibles des cascades en trop restent dans le pool (jusqu'à `release()`), sans être dessinées ni lues ; elles ne rétrécissent pas. (f) **Tests** : `TestEngineShadowPass` +4 (pipeline refusé, programme refusé avec le lanceur de la façade qui dessine encore, `release()`, génération après un changement de résolution) et des octets écrits à la main pour les offsets des push constants.
- **Pour la suite.** R4.3c : les récepteurs d'ege liront `getDepthTexture()` et la génération de `shadowMap.*` dans le pool (`ScenePasses.generation`). R4.4 et R4.5 : un lanceur passe à l'API en répondant `drawsThroughRenderApi()` et en donnant à `ShadowDepthDraw.draw` des `GpuBuffer` (les `VertexArray` de dementia, `ResourceVirtualArrayObject` d'eMapRender : ce dernier a déjà `drawInfo()`), la transformée étant celle du lanceur ; l'ordre des lanceurs ne compte pas (le tampon garde le minimum). Un second `Environement` ne partage pas les cartes (un pool par environnement).

### 8.4 R4.3c : les composants de rendu d'ege sur l'API (2026-12-04, fait)

Commits ege : `51564fb` (composants, `MeshDrawer`, shaders natifs, tests, cliquet) et `dc2ab0f` (les shaders de `scene-check` passent natifs). Aucun changement dans gale (hors ce texte), loader3d, dementia, eMapRender, les éditeurs.

- **Ce qui est fait.** `render/MeshDrawer` (un par couple de shaders, `SceneDraw.drawer(vertex, fragment)`) : charge le programme (natif, ou hérité sur le périphérique OpenGL tel que la façade le compile), lie le set 0 (`ViewSet0`), le set 1 (`MaterialSets` : au plus quatre textures et le bloc `Material`, retrouvés par nom dans la disposition du programme, refaits quand la texture ou le matériau change), le set 2 (`LightBlock` : `in_lights[8]`, les uniformes libres d'un programme hérité) et la push constant `in_matrixTransformation` ; un pipeline par disposition de sommets, topologie et culling, fait au premier dessin (un échec est retenu, une erreur). `MipTexture` (PNG décodé, mipmaps faites dans la passe `AHEAD` `render.prepare`) ; `SceneDraw` (dessinateurs, vue, cartes d'ombre) possédé par `EngineRender`. Les 7 `ComponentRender*` ont un constructeur à quatre `Uri` (shaders hérités en repli paresseux, natifs) ; l'ancien à deux `Uri` garde son programme de la façade. Parties héritées dépréciées et gardées (`renderThroughFacade`, `SceneView.fromFacade`), l'unique `OpenGL.updateAllFlags()` est dans `ComponentRender.flushFacadeFlags()`. `MeshGenerator` (`Topology.LINES`) et `ComponentDynamicMeshsVoxelMap` (`Topology.TRIANGLES`) sur `Topology`.
- **Shaders portés.** `wireColorNative.*` (la grille d'`Ege3DSceneWidget`, par `ComponentRenderColoredStaticMesh`) et `simple3DNative.*` (**ne sert à rien aujourd'hui** : aucun composant ne le prend ; `ComponentRenderMeshFlatColor` des éditeurs dessine par l'API avec le `terrainFlat` **hérité** d'eMapRender, que le périphérique OpenGL compile comme la façade), includes `ege:lights.glsl` (bloc `Draw`, `Light in_lights[MAX_LIGHT_NUMBER]`, 80 o std140) et `ege:shadow/csm_view.glsl` (constantes, `computeBias`, `selectCascade` sur le bloc `View`). Second commit : `shadowMaterialNative.*` et `basicPaletteNative.*` de `scene-check` (`SCENE_SHADERS=legacy|native` dans `tools/scene-check.sh`, exécution `shader-build-test` dans le `pom`).
- **Repli** (règle de R4.3b gardée) : un programme natif qui ne charge pas (build sans shaders natifs) fait dessiner le composant par la façade, avec un seul avertissement (INFO pour une source héritée) ; de même un programme dont ege n'écrit pas tous les uniformes ou échantillons, un maillage dont le VAO n'est pas encore envoyé (la frame suivante dessine par l'API), une vue sans `renderAhead` (la façade dessine).
- **Cliquet** : `OpenGL.` 165 → **160**, `GlInterop.` **2** inchangé, caché 160 → **153**.
- **Parité des pixels.** Les 6 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, base jamais réenregistrée), `village_day` aussi sous `-Dgale.debug=true` ; les 4 scènes de `scene-check` à 0 px en **hérité puis en natif** (journal : « drawn through the render API », dialecte hérité puis natif) ; les deux éditeurs (eMapFactory, eMapFactoryZeroK, Xvfb à moi), 4 modes de vue après la carte de démo : **0 px** sur les 10 captures avant / après, sans erreur GL.
- **Restitutions** (sonde sur `GlStateCache.handBackCount()`, non commise) : dementia inchangé (`village_day` 4, `night_fog` 5, `range` 9 par frame : ses lampes restent sur la façade, voir les écarts). Éditeurs : 0 ou 1 par frame avant (1 sur 18 % des frames), **1 par frame** après (la grille et les objets par l'API, puis `onDrawScene` par la façade : +1 prévu en §3.8).
- **État appliqué** (sonde dans `flushFacadeFlags` et dans le pipeline, scène de test à un entité par composant, avant / après) :

| état | façade (avant) | API (après) |
|---|---|---|
| blend | coupé (`flag_blend` faux au dessin) | `BlendState.OPAQUE` (**corrigé** : la première version mettait `ALPHA`, §3.4 en supposait un) |
| profondeur | test `LESS`, écriture | `DepthState.LESS_WRITE` |
| culling | coupé ; actif face arrière si l'image n'a pas d'alpha (`ResourceTexture.bindForRendering`) | `NONE` ; `BACK` pour une image sans alpha |
| polygone | `FILL`, sans décalage | `FILL`, `DepthBias.NONE` |

  Vérifié pour les 7 composants. Les images à 0 px avec `ALPHA` (alpha à 1 partout) n'auraient pas montré l'écart : seule la sonde l'a vu.
- **Écarts avec la conception.** (1) **Les lampes de dementia restent sur la façade** : `lampPalette` écrit des uniformes que ege ne connaît pas (`MeshDrawer.refusal()`) et a un `#include "shadow/csm.glsl"` sans préfixe, que `loadProgram` de gale résout dans sa propre bibliothèque ; elle passera à l'API quand dementia la portera (hors lot : dementia ne se modifie pas). D'où les 0 px de dementia et les restitutions inchangées. (2) **Un programme hérité à include sans préfixe** reste à la façade ; les shaders hérités de `scene-check` prennent `ege:shadow/csm.glsl` (marche pour gale et pour l'assembleur d'ege). (3) **Limites de `ShaderBuild`** : pas de tableaux entre étages (varyings aplatis), `discard` devient `terminateInvocation` (`GL_EXT_terminate_invocation`). (4) **Première frame** (corrigé par le sous-lot de relecture) : une texture n'est prête qu'après la passe `AHEAD` ; elle est donc demandée **à l'ajout du composant** (`EngineRender.componentAdd` appelle `ComponentRender.attachScene`, et `addFriendComponent` redemande quand une `ComponentTexture(s)` arrive), le premier `renderAhead` la prépare et la frame 1 dessine déjà par l'API. Ne passe par la façade que la texture donnée après coup (`ComponentTextures.setTexture` une fois le composant ajouté : demandée au premier rendu, prête à la frame suivante) ou dont la préparation a échoué (erreur du périphérique : redemandée à chaque rendu tant qu'elle n'est pas faite, jamais abandonnée ; seul un PNG illisible est abandonné pour de bon ; un périphérique remplacé, une texture détruite : refaites). (5) **Vues sans `renderAhead`** (les insets de dementia, qui dessinent leurs cartes dans leur passe) : elles utilisent le `SceneDraw` de l'environnement, dont la carte factice et les textures sont faites par le `renderAhead` de la vue principale ; un inset dessine donc par l'API **dès la frame 1** quand ce `renderAhead` a eu lieu avant lui dans la frame (avant le correctif : à partir de la frame 2), et par la façade sinon. Un environnement qui n'appelle jamais `renderAhead` reste à la façade. Sous une API où la façade lève (`FacadeMode.isUsable()` faux) un composant que l'API ne peut pas dessiner cette frame n'est **pas dessiné** (un seul `WARN` pour tous), sans repli ; `SceneView.fromFacade` n'a alors pas de projection. (6) **`flushFacadeFlags`** regroupe les sept appels à `updateAllFlags`. (7) **Varyings** : les shaders natifs de `scene-check` (`shadowMaterialNative`, `basicPaletteNative`) utilisent **25 locations de varyings**, au-dessus des 16 que Vulkan garantit (`maxVertexOutputComponents` minimal) : sans conséquence sous lavapipe et Mesa, **limite pour de vrais GPU** (les 8 `io_toLightVector*` et `io_fragPosLightSpace*` ne sont plus des tableaux, `ShaderBuild` n'en veut pas entre étages) ; non empaquetés (changerait le calcul, donc le 0 px). À traiter avec les shaders natifs de dementia (R4.4/R4.5).
- **Tests** : `MeshDrawerTest` (7 : un dessin par requête, blocs aux offsets de la réflexion, état des pipelines, set 1 refait à la texture et au matériau, bloc `Material` écrit, avertissement unique d'un programme natif qui ne charge pas, uniformes étrangers laissés à la façade, pas de passe : pas de dessin), `FacadeRatchetTest` 160 / 2 / 153. Suite d'ege : **224** tests verts (`EnvironementPassesTest` et `TestEngineShadowPass` ajustés : la passe `render.prepare` s'ajoute en `AHEAD`, et fait une fois la carte d'ombre factice). `-o compile -Dexec.skip=true` d'eMapRender, eMapFactory, eMapFactoryZeroK et dementia : verts, sans les modifier ; ege installé.
- **Correctifs de relecture (R4.3c bis).** (1) `MipTexture` : redemandée tant qu'elle n'a pas de texture ou qu'elle est d'un autre périphérique (`SceneDraw.mipTexture` + `needsPrepare`), seule une erreur de décodage est définitive. (2) Textures demandées à l'ajout du composant ; façade inutilisable : pas de repli (`ComponentRender.facadeUsable`). (3) La texture et le programme de la façade (`ResourceTexture`, `ResourceProgram`) ne sont faits qu'au premier repli (`ComponentTexture`, `ComponentTextures`, constructeurs à deux `Uri`) : un composant dessiné par l'API n'a qu'un exemplaire de chaque. (4) `ComponentRender.releaseApi()` (ses `MaterialSets`, via `materialSets()`) est appelé par `EngineRender.componentRemove` et `release` : 100 ajouts / retraits laissent le nombre d'objets du périphérique inchangé. (5) **Blend** : la prémisse « `Ege3DSceneWidget` coupe le blend avant `env.render` » est **fausse** : le widget n'y touche pas ; l'état est celui laissé par les widgets dessinés avant lui (ewol allume le blend dans `Window.sysDraw`, `CompositingText`/`Icons`/`SVG` l'éteignent après leur dessin). Dans les deux éditeurs la sonde a mesuré `blend=false` pour les deux seuls composants qu'ils dessinent par la façade (`ColoredStaticMesh`, `FlatColor`, alpha des couleurs à 1) : l'API en `OPAQUE` ne change aucune image (0 px sur les 10 captures, rejouées après correctif). Un 3D dessiné en premier dans la fenêtre aurait le blend allumé côté façade et resterait opaque côté API, tant qu'une couleur n'a pas d'alpha < 1 : non couvert par une image ; imposer l'état au début de `Ege3DSceneWidget.onDraw` coûterait un `OpenGL.` au cliquet, à faire quand la façade part (R4.6). (8) `Material.getVersion()` (stamp global unique, ajouté à `org.atriasoft.ege.Material` : seul celui de loader3d en avait un) clef du bloc `Material`, sans allocation par dessin ; `SetCache` garde 4 jeux (les plus récemment utilisés, le reste par `destroyLater`), un par carte d'ombre ou par vue : les insets qui échangent les cartes d'un récepteur hérité ne refont plus son set 1 à chaque dessin ; `ViewSet0.maps` rend la même liste pour une vue.
- **Ce que R4.3h doit faire** (non fait ici). (a) `EngineRender.render` lit toujours la projection dans la pile de la façade (`SceneView.fromFacade`) : la `SceneView` doit venir du contexte de passe (caméra et projection données par l'appelant) ; (b) `Environement.render` fait toujours `setCameraMatrix` de la façade ; ces deux appels sont ce qui empêche ege de tourner sous Vulkan avec la façade qui lève, avec la dépendance aux shaders hérités des appelants (dementia, éditeurs). Cliquet après ce lot : `OpenGL.` 160, `GlInterop.` 2, caché 153 (inchangés : un import de `FacadeMode` de plus, un import mort de `OpenGL.RenderMode` de moins).
- **Vérifié après les correctifs.** Suite d'ege : **244** tests verts (224 + 20 : `MipTextureTest`, `ComponentRenderApiTest`, `ComponentRenderFacadeTest`, `MaterialSetsTest`, `SetCacheTest`, `LightBlockTest`, `ViewSet0Test` ajusté), ege installé, `-o compile -Dexec.skip=true` d'eMapRender, eMapFactory, eMapFactoryZeroK et dementia verts sans les modifier ; les 6 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`) ; les 4 scènes de `scene-check` à 0 px en hérité et en natif ; les deux éditeurs (Xvfb à moi, `-Dgale.debug=true`, 4 modes de vue) : **0 px** sur les 10 captures contre celles d'avant R4.3c et d'après, sans erreur GL ni exception.
- **Pour la suite.** R4.3d et suivants : `SceneDraw` est le point d'entrée des dessins de la vue ; un composant qui veut l'API appelle `apiDrawer(context)`. Un shader hérité n'est porté qu'avec ses includes préfixés.

### 8.5 R4.3d : la skybox d'ege sur l'API (2026-12-04, fait)

Commit ege : `07b6e11` (un seul : le code, les shaders, les tests, `CLAUDE.md`, le cliquet). Aucun changement dans gale (hors ce texte), loader3d, dementia, eMapRender, les éditeurs.

- **Ce qui est fait.** `render/SkyboxDrawer` (un par `EngineSkybox`, sur le modèle de `ShadowDepthDrawer` et `SkyRenderer`) : programme natif, cube unité en tampons statiques (8 sommets `FLOAT3`, 36 index `UINT32`), un pipeline, bloc `Draw` du set 2 (`in_matrixProjection` en [0, 1] par `ClipSpace.zeroToOne`, `in_matrixView`), cube au set 1 par un `SetCache` (refait quand la texture change ou meurt), objets faits sur le périphérique du premier dessin, refaits sur un autre, rendus par `destroyLater` à `release()` (appelé par `Environement.release()`). `EngineSkybox.render` dessine par lui dans la passe de la vue (`Step.BACKGROUND`, premier dessin) ; la rotation du ciel reste multipliée dans la vue sur le CPU (pas le set 0 : la skybox ne reçoit pas d'ombre). La passe `AHEAD` `skybox.prepare` demande le cube (`prepareCubeMap`, fil de rendu, hors passe) : un cube pas encore envoyé ne dessine pas de ciel cette frame (ni API ni façade) et se redemande à la suivante.
- **Shaders** : `skyboxNative.vert/.frag` (`#version 450`, `xyww` : le plan lointain dans les deux conventions, lint mécanique), nouveaux. `skybox.vert/.frag` hérités gardés pour le repli.
- **État, mesuré puis égalé.** Sonde (non commise) sur l'état GL appliqué pendant le dessin de la façade, scène `skybox` de scene-check : blend coupé, culling coupé (face arrière, CCW), test de profondeur actif, `LEQUAL`, écriture de profondeur active, pas de scissor ni de décalage de polygone, masque de couleur plein. Pipeline : `RasterState.DEFAULT`, `DepthState(true, true, LEQUAL)`, `BlendState.OPAQUE`, échantillonneur `LINEAR_CLAMP` (celui que gale donne au cube pour la façade). Les éditeurs et dementia n'ont pas de ciel d'ege (grep : `EngineSkybox` n'est nommé que par `InsetRenderer`, qui l'appelle quand une configuration est posée, ce qu'aucun ne fait) : pas de vérification à l'exécution des éditeurs pour ce lot.
- **Repli** (règle de R4.3b/c) : la façade dessine le ciel (programme et cube hérités, faits au premier repli seulement) quand aucune passe de vue avec des pixels n'est ouverte ou que le programme natif ne charge pas (avertissement unique de `SkyboxDrawer`). Sous une API où la façade ne tourne pas (`FacadeMode.isUsable()` faux) : pas de repli, pas de ciel, un seul avertissement ; la façade n'est jamais appelée (`SceneView.facadeUsable()`, `fromFacade` sans projection).
- **Cliquet** : `OpenGL.` 160 → **158**, `GlInterop.` **2**, caché 153 → **151** (la ligne du plan disait ≈ 148 / 2 : elle comptait la façade partie, or elle reste en repli).
- **Écarts avec la conception.** (1) Le repli de la façade reste (cliquet ci-dessus). (2) La façade lisait la vue dans `OpenGL.getCameraMatrix()` et la projection dans `OpenGL.getMatrix()` ; la vue vient maintenant de `camera.getConvertionMatrix()` (identique dans tous les appelants : `Environement.render` et `InsetRenderer` posent exactement cette matrice) et la projection de `SceneView.fromFacade`, comme `EngineRender`. (3) Le repli n'écrit plus l'uniforme du sampler du cube (`uniformInt(cubeMap, 0)`) : 0 par défaut, le cube est lié à l'unité 0 ; un `uniformInt` et un `getUniform` de moins au cliquet caché. (4) Le dessin garde l'écriture de profondeur de la façade (une valeur 1 sur un fond effacé à 1 : sans effet, mais égale à ce que la façade appliquait). (5) **Pour R4.3h** : `ResourceTextureCubeMap` de gale lit `OpenGL.hasContext()` quand il est fait, ce qui lève sous Vulkan : la skybox ne peut pas y charger son cube avant que gale ne le change (hors de ce lot). **Corrigé à la revue** : la version d'origine laissait `skybox.prepare` lever à chaque frame sous Vulkan (`ScenePasses` n'attrapait rien : tout `renderAhead` s'arrêtait) et son test ne le voyait pas (il faisait le cube sous OpenGL avant de passer en `VULKAN`). Maintenant `prepareCubeMap` ne fait pas le cube tant que la façade n'est pas utilisable (`SceneView.facadeUsable()`), avec un seul avertissement, et `ScenePasses.renderAhead` isole chaque étape `AHEAD` (une étape qui lève est journalisée une fois en ERROR, les autres tournent ; les étapes de la vue et `AFTER` ne sont pas isolées : elles tournent dans une passe ouverte, un encodeur à moitié écrit ne se rattrape pas). Test : `TestEngineSkyboxPass` sous `VULKAN` sans cube fait avant (aucune levée, un avertissement, l'autre étape `AHEAD` tourne à chaque frame), `ScenePassesTest` (une étape qui lève).
- **Parité des pixels.** Les 6 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`, références commises), les 4 scènes de `scene-check` à **0 px** en hérité et en natif (journal de la scène `skybox` : « the sky is drawn through the render API »). Restitutions : aucune de plus dans scene-check (le ciel est le premier dessin et rien de la façade ne le suit dans la scène) ; non mesurées avec la sonde.
- **Tests** : `SkyboxDrawerTest` (7 : la réflexion réelle du build, un dessin indexé de 36 index dans une passe, bloc `Draw` aux offsets, état égal à celui de la façade suivi sous le backend nul, set refait avec le cube et jamais pour le même, cube nul ou détruit ou vue vide sans dessin, nouveau périphérique et `release`, programme qui ne charge pas : un seul avertissement, cube vu de l'intérieur), `TestEngineSkyboxPass` (2, gale sans tête : un dessin dans une passe une fois le cube envoyé ; façade inutilisable : rien dessiné et un seul avertissement), `EnvironementPassesTest` ajusté (la passe `skybox.prepare`), `FacadeRatchetTest` 158 / 2 / 151. Suite d'ege : **253** tests verts (244 avant). ege installé ; `-o compile -Dexec.skip=true` d'eMapRender, eMapFactory, eMapFactoryZeroK et dementia : verts, sans les modifier.

### 8.6 R4.3f : les vues de débogage d'ege sur l'API (2026-12-04, fait)

Commit ege : `acc3378` (un seul : code, shaders, tests, `CLAUDE.md`, cliquet). Rien changé dans gale (hors ce texte), loader3d, dementia, eMapRender, les éditeurs.

- **`render/ShapeRenderer`** : segments et triangles d'une couleur ; `begin(passe, projection, vue)`, `lines` / `triangles`, `end`. Programme `shapeNative.vert/.frag` (jumeau de `simple3D` : même produit projection x vue x transformation, alpha 0,3 dans l'étage de sommets comme l'ancien programme ; `Draw` du set 2 = projection en [0, 1] par `ClipSpace.zeroToOne` et vue ; transformation et couleur en push constants, 80 octets). Sommets écrits à chaque dessin dans l'anneau de la frame (`ViewPass.transientVertices(bytes)`, ajouté, sur `Frame.transientVertices`), un pipeline par (topologie, test de profondeur, écriture, mélange), faits au premier dessin. État : `depthTest` = test `LESS`, l'écriture seulement avec le test (`lines(..., true, false)` = ce que donnait `drawLine(..., false, true)`), alpha < 1 mélangé en `ALPHA`, pas de culling. Sans passe de vue avec des pixels, sans projection ou programme natif absent : rien de dessiné, un seul avertissement ; **pas de repli sur la façade** (la classe de gale n'est plus nommée dans ege : sources principales 0, le compteur caché la comptait 3 fois).
- **`EnginePhysics`** dessine par lui (projection de `SceneView.fromFacade`, vue = `camera.getConvertionMatrix()` comme en R4.3d), libéré par `Environement.release()`. **`ComponentPhysics.renderDebug(ShapeRenderer)`** : la signature change, le corps reste vide (il était vide : dessiner les formes de collision changerait toutes les scènes qui ont des corps ; à décider par l'utilisateur, ce qui se dessinerait est le contour de chaque `CollisionShape` du corps). La scène de débogage de scene-check dessine sa ligne jaune par `ShapeRenderer` (`ViewPass.current()`, vue de la caméra, projection de la scène).
- **`render/DepthThumbnailDrawer`** : un quad de 6 sommets en tampon statique (`fullscreenQuadNative.vert` : position et coordonnée de texture, `shadow/debugDepthNative.frag` : l'arithmétique de `debugDepth`), pas de test ni d'écriture de profondeur, pas de mélange, un set 1 par carte (`SetCache`), le viewport de la passe posé par vignette et rendu par `finish` (le rectangle prend l'origine du viewport de la vue, ce que la façade ignorait : identique pour une vue à l'origine). Sans passe ou programme natif absent : rien de dessiné, un avertissement ; pas de repli. `EngineShadow` perd ses programme, VAO, uniforme et ses appels du compare (`setTexture2DCompareNone` / `ShadowCompare`).
- **Écart avec la conception : l'échantillonneur.** Le plan dit `NEAREST_CLAMP`. La façade lisait la carte (1024 x 1024, montrée à 600 px) avec le filtre de la texture, **linéaire** (`SamplerDesc.SHADOW`), seul le mode de comparaison coupé pour le dessin. Mesure : avec `NEAREST_CLAMP`, scene-check `debug` donne **53 px** de différence (`compare -metric AE`; 9 581 pixels différents d'au moins 1 niveau, jusqu'à 22 niveaux, tous dans la vignette), avec `LINEAR_CLAMP` **0 px** et les 4 scènes identiques à l'octet à la sortie de R4.3d. Le code choisit donc `LINEAR_CLAMP` sur un `GlDevice` (là où la parité est mesurée) ou quand `DeviceCapabilities.linearFilterFormats()` contient le format de la carte (corrigé à la revue : la version d'origine disait `NEAREST_CLAMP` sur tout autre périphérique), `NEAREST_CLAMP` sinon : un format de profondeur n'est pas garanti filtrable en linéaire (Vulkan : fonctionnalité de format optionnelle). **À trancher par l'utilisateur** si le plan doit l'emporter (alors la vignette change de pixels et la référence de scene-check `debug` serait à réenregistrer, ce que je n'ai pas fait).
- **Outil de comparaison** (corrigé en 8.7) : `compare -metric AE -fuzz 0%` d'ImageMagick 7 (Q16-HDRI) ne compte pas des pixels entiers : un écart de 1 niveau pèse environ 1/255 (100 pixels à +1 donnent 0,29, tronqué à 0 par `awk`). Le « 0 pixel » de `scene-check.sh` tolère donc quelques pixels à un niveau près. Mesuré : à la sortie de R4.3d déjà, **20 pixels** de la scène `debug` (texture du sol, écarts de 1 à 9 niveaux, mêmes en hérité et en natif) diffèrent de la référence commise sans que l'outil le dise ; la sortie de R4.3f est identique **à l'octet** à celle de R4.3d, pour les 4 scènes, hérité et natif. Je n'ai pas cherché d'où viennent ces 20 pixels (non liés à ce lot).
- **Cliquet** : `OpenGL.` 158 → **145**, `GlInterop.` **2**, caché 151 → **143** (l'estimation du plan, ≈ 81, comptait aussi R4.3e et la sortie des replis ; ici les vignettes et les formes n'ont pas de repli, le reste est inchangé). `ResourceColored3DObject` : 3 → **0** dans les sources d'ege (restent les exemples `ege/samples`, hors du cliquet, et les éditeurs, R4.6). `debugDepth.frag` hérité n'est plus utilisé, gardé jusqu'à la sortie du dialecte hérité.
- **Parité des pixels.** 6 scènes de dementia à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`), 4 scènes de scene-check à **0 px** en hérité et en natif (journaux : « the debug shapes / the thumbnails of the shadow maps are drawn through the render API »). Aucune référence réenregistrée. Les éditeurs n'utilisent ni les vignettes ni `EnginePhysics` (grep) : pas de vérification à l'exécution de ce lot.
- **Tests** : `ShapeRendererTest` (6 : dessins dans une passe, push constants, état et un pipeline par état, rien sans passe / projection / sommets avec un avertissement, nouveau périphérique et `release`, programme qui ne charge pas), `DepthThumbnailDrawerTest` (5 : un dessin par carte, état d'une surcouche, un set par carte, carte absente ou détruite, vue vide, nouveau périphérique, un avertissement). Suite d'ege : **264** tests verts (253 avant). ege installé ; `-o compile -Dexec.skip=true` d'eMapRender, eMapFactory, eMapFactoryZeroK et dementia verts, sans les modifier.

**Revue de R4.3d et R4.3f (2026-12-04).** Corrigés : la skybox sous Vulkan et l'isolation des étapes `AHEAD` (8.5 ci-dessus) ; l'avertissement des vignettes d'`EngineShadow`, répété à chaque frame (maintenant un drapeau remis à zéro après un dessin réussi, comme `ShapeRenderer`) ; l'échantillonneur des vignettes (ci-dessus) ; `ViewPass.frame()` remplacé par `ViewPass.transientVertices(bytes)` ; dans la skybox, le cube absent est écarté avant les deux branches (pas de repli façade avec un cube non lié). Tests ajoutés : état de `ShapeRenderer` comparé à l'état suivi de la façade, sommets dans l'anneau et aucun tampon par frame, viewport de la vignette posé puis rendu par `finish`, les deux branches de l'échantillonneur (la branche `GlDevice` n'est pas testable sur le périphérique nul), nombre d'avertissements des vignettes.

### 8.7 Filet d'images exact (2026-12-04)

Commits : ege `5cba32d` (scene-check), dementia `688467fc` (images de référence), ege `b3e9e19` (lanceurs d'ombre).

- **Ce qui était faux.** `compare -metric AE -fuzz 0%` d'ImageMagick 7 (7.1.2, Q16-HDRI) pèse chaque pixel différent par son
  écart : 20 pixels à 1 niveau donnent 0,026. `scene-check.sh` tronquait ce nombre (`printf "%d"`) : quelques pixels à quelques
  niveaux passaient pour « 0 px », en `compare` comme dans les « deux dessins égaux » de `record`, depuis sa création (`9ea7f6e`).
  `reference-images.sh` comparait le flottant à `REF_MAX_PIXELS` : strict à 0 (les « 0 px » de dementia de ce document sont
  justes, recomptés : 6 × 0), mais il affichait le compte tronqué et son défaut de 100 voulait dire 100 pixels pondérés.
- **Corrigé.** Les deux scripts comptent des pixels entiers : un pixel compte une fois quand un de ses canaux (RGBA) diffère de
  plus de FUZZ % de l'étendue d'un canal (0 : un niveau suffit) ; la ligne donne aussi le plus grand écart en niveaux, l'image de
  différence reste (la référence pâlie, les pixels différents en rouge). `selftest` vérifie le compte sur des images synthétiques
  (1 et 255 niveaux, alpha, gris, fuzz 0 et 2, tailles différentes ; l'ancien compte y échoue partout).
- **Ce qu'il cachait** (scene-check contre les références commises, hérité = natif). La sortie d'`ab8fdcd` (référence), rebâtie
  aujourd'hui, est à 0 px exact : les écarts viennent des lots, pas de l'environnement. Bissection : R4.3a, R4.3d, R4.3f n'ajoutent rien.
  - **R4.3b `519d931`** : `materials` 11 px, `skybox` 1, `postprocess` 10, `debug` 20 (1 à 9 niveaux : le sol, un pixel d'une
    vignette). Cause : la matrice lumière poussée aux lanceurs de l'API, convertie sur le CPU (`ClipSpace.zeroToOne`), arrondit
    autrement que la transformation du viewport de la façade (8.3 : jusqu'à 40 % des texels d'une cascade à une unité des 24 bits) ;
    une unité bascule des échantillons du PCF. Preuve : programme natif retiré (lanceurs sur la façade), les trois scènes à 0.
    **Corrigé** : la matrice des récepteurs, en [-1, 1], est poussée telle quelle et `depthPassNative.vert` convertit après le
    produit, `z = (z + w) / 2` ; avec le w = 1 d'une lumière orthographique, c'est le `z * 0,5 + 0,5` de la façade, au bit.
    L'essai de 8.3 (« ne change aucune image ») était mesuré avec l'outil tronqué.
  - **R4.3c `51564fb`, visible depuis `dc2ab0f`** (avant lui, l'include `shadow/csm.glsl` des shaders hérités de scene-check ne se
    résolvait pas dans le chargeur de l'API et les composants retombaient sur la façade) : `materials` 1 px, 23 niveaux, au coin d'un
    cube. Cause : la vue en [0, 1] arrondit la profondeur autrement. `cube.png` a un alpha : ni la façade (mesuré dans le scratch :
    `GL_CULL_FACE` coupé, `LESS`) ni l'API ne cullent, et au bord de la silhouette la face arrière, à profondeur quasi égale, passe
    devant la face avant. Preuves : `CullMode.BACK` rend 0 px (ce n'est pas l'état de la façade : pas un correctif) ; la
    conversion dans le shader (projection en [-1, 1], `z = (z + w) / 2`) laisse l'écart (en perspective, la façade fait
    `z * rcp(w) * 0,5 + 0,5`, l'API `z' * rcp(w)` : pas les mêmes arrondis).
- **Comptes après** : `materials` **1 px** (R4.3c), `skybox` 0, `postprocess` 0, `debug` **1 px** (1 niveau, la vignette d'une
  carte : un sommet que le découpage du sol par le volume de la lumière crée est interpolé en [0, w], pas en [-w, w]), en hérité
  et en natif ; dementia 6 × 0 px, avec l'ege corrigé. Suite d'ege verte.
- **Tranché le 2026-12-04 (l'utilisateur) : réenregistrés** (ege `bf47b40`, deux dessins égaux ; les 4 scènes à 0 px en hérité et en
  natif). L'arrondi de la profondeur [0, 1] des passes de l'API est accepté : c'est la convention de l'API, la même sous GL et Vulkan.
  Ce qui suit est le constat d'avant la décision.
- **Constat** : ces 2 pixels ne se rattrapent pas dans ege. `GlRenderPass` pose `glClipControl(ZERO_TO_ONE)`
  pour chaque dessin de l'API ; dans cette convention ni la profondeur d'une perspective ni un sommet né d'un découpage ne
  retrouvent les arrondis de la façade. Seule une passe de l'API dessinée en [-1, 1] sur le périphérique GL (gale) les rendrait au
  bit ; sinon, réenregistrer `materials` et `debug` en le disant. Rien n'a été réenregistré : scene-check échoue sur ces deux
  scènes à 0 px tant que ce n'est pas décidé.

### 8.8 R4.3e : le post-process d'ege sur l'API (2026-12-04, fait)

Commits ege : `4e9db1d` (code, shaders, `CLAUDE.md`, cliquet) et `0d96280` (tests). Rien changé dans gale (hors ce texte et `SHADER_LINT.md`), loader3d, dementia, eMapRender, les éditeurs, ewol.

- **Inventaire** (qui utilise le post-process). Chemins d'ege : `EnginePostProcess` (silhouettes dans un FBO de la façade, effets, `ViewPass.suspend()`), `PostProcessResources` (FBO, trois programmes hérités, quad), `OutlineEffect` / `TintOverlayEffect` / `AdditiveOverlayEffect`, `ComponentPostProcess`. Utilisateurs : la scène `postprocess` de scene-check (deux tours, un contour, une teinte) et les deux éditeurs, par `ToolObjectSelector` (contour + lueur sur l'objet sélectionné). **dementia n'a aucun `ComponentPostProcess`** (grep : aucune occurrence), eMapRender non plus. Les propriétaires d'une vue qui a un post-process appellent `renderShadowMaps` (= `renderAhead`) : `Ege3DSceneWidget` (éditeurs), `SceneCheckApplication` ; `GameSceneWidget` et `LabView` (dementia) le font aussi mais n'ont aucun effet. **Pas tous** : `ege/samples`, `mapFactory/EgeScene.java:123` (une ancienne copie de l'éditeur, qui a `ToolObjectSelector` et donc des effets) appelle `env.render(20, "default")` sans `renderAhead` ni `ViewPass` ouverte : le post-process n'y dessine plus rien. Cet échantillon est supprimé par R4.3i (Q-R4-5 (a)), donc rien à porter ; l'effet y était perdu en silence avant la revue, il avertit maintenant une fois par vue (chemin « aucune passe ouverte »). Les autres échantillons n'ont aucun `ComponentPostProcess`.
- **Silhouettes en `AHEAD`** (`postprocess.silhouettes`, déclarée par l'engine) : par composant qui a des effets, un maillage et une position, une passe `ege.silhouette` dans la cible `silhouette.<n>` du pool (R8 et sa profondeur, `TargetSize.ofView`, une par entité et par vue) : couleur effacée à 0 et gardée, profondeur effacée à 1 et jetée ; le maillage (`drawInfo()`, flux de positions seul) en blanc, `LESS_WRITE`, `OPAQUE`, sans culling, plein. **La passe est ouverte même quand le maillage n'est pas encore envoyé** : la cible est effacée, un effet ne lit jamais ce qu'une frame précédente y a laissé. La cible d'un composant sans effet ou retiré retourne au pool (`drop`) au `renderAhead` suivant ; `Environement.release()` appelle `EnginePostProcess.release()` (programmes, quad, sets en `destroyLater`).
- **Effets en `OVERLAY`** (`render(delta, camera)` reste le point d'entrée : un engine d'appelant peut l'envelopper, la vue est portée par un champ posé pendant l'étape) : un quad plein écran de 6 sommets, la silhouette en set 1 (`NEAREST_CLAMP`, le filtre et les bords de la texture de la façade), un set par silhouette dans un `SetCache` clé (texture, génération) — refait au redimensionnement —, pas de test ni d'écriture de profondeur, `ALPHA` pour le contour et la teinte (le `blendFuncAuto` de la façade), `ADDITIVE` pour la lueur (`SRC_ALPHA, ONE`). Le pipeline porte l'état : rien à restaurer ; **la passe de vue n'est plus coupée** (`ViewPass.suspend()` : déprécié, plus aucun appel dans ege).
- **Shaders natifs** : `silhouetteNative.vert/.frag`, `outlineNative.frag`, `maskOverlayNative.frag` (+ `fullscreenQuadNative.vert` déjà là). `discard` devient `terminateInvocation` (`GL_EXT_terminate_invocation`) ; `Draw` du set 2 pour la projection, la vue, les couleurs ; transformation en push constants ; la projection est convertie en [0, 1] par `ClipSpace.zeroToOne` (la silhouette est un blanc constant : la profondeur ne change que l'auto-occlusion, pas la couverture, d'où la parité). Les cinq shaders hérités (`silhouette.*`, `outline.frag`, `maskOverlay.frag`, `fullscreenQuad.vert`) sont supprimés ; `SHADER_LINT.md` : leurs cinq lignes et les comptes retirés (à la main : une régénération lit aussi l'état des autres modules).
- **Écarts avec la conception.** (1) **Pas de repli sur la façade** : il aurait gardé le FBO de la façade et `suspend()`, que le lot supprime ; un programme natif absent, ou une vue dont le propriétaire n'a pas appelé `renderAhead`, ne dessine aucun effet, avec un seul avertissement **par vue** (un ensemble de noms de vues : l'indicateur d'engine de la première version se renversait à chaque frame pour une vue principale avec `renderAhead` et une incrustation sans). (2) **Les cibles sont faites par l'engine dans `record`** (comme `EngineShadow`), une par rang d'entité montrée (`silhouette.<i>`) et par vue, pas par des `writes()` déclarés : la vue des appelants historiques n'a pas de rectangle (`SceneView.legacy`), la taille vient du rectangle de la vue sinon du viewport de la façade (2 `OpenGL.getViewportSize()` : ils partent avec R4.3h, qui donne un rectangle à la vue). (3) **Retours à la façade : +1 par passe de silhouette.** La première version de ce texte attribuait le retour de la silhouette à l'appel de façade qui la suit et proposait de ranger les appels de `Ege3DSceneWidget.onDraw` avant `renderAhead` : c'était faux. Chaque passe de l'API qui se ferme appelle `restoreForFacade` (`GlRenderPass.java:555`), qui compte un retour (`GlStateCache.java:1147`) dès que l'API a écrit depuis le dernier appel, **qu'un appel de façade suive ou non** : déplacer les appels de la façade d'`onDraw` ne change donc rien, et R4.3h n'a rien à y ranger. Mesure refaite (2026-12-04, sonde `GlStateCache.handBackCount()` dans une copie d'ege hors dépôt avec des marques, éditeur eMapFactory sous Xvfb à lui, deux objets posés, la sélection et le survol par `ToolObjectSelector`) : **avant** (`877b73c`) 2 par frame quel que soit le nombre d'objets à effets (sans effet, sélectionné, sélectionné + survolé, survolé : 2, les deux dans `env.render` et `onDrawScene`, la passe de vue coupée) ; **après** : sans effet 2, **un objet à effets 3** (marques : `ahead+1 env.render+1 onDrawScene+1`), **deux objets à effets (sélection + survol) 4** (`ahead+2 …`). C'est +1 par silhouette et par frame, chacune étant une passe de l'API fermée. Remède, pour R4.3h ou après, au choix : (a) **une seule passe de silhouettes** pour toutes les entités (une cible par vue, un canal chacune dans un RGBA8 avec un masque d'écriture couleur par entité, quatre entités au plus par cible ; sans profondeur, car le blanc constant donne la même couverture avec ou sans elle : la profondeur ne servait qu'à l'auto-occlusion) : +1 par frame quel que soit le nombre ; il faudrait un masque d'écriture dans l'état de pipeline, un canal à choisir dans `maskOverlayNative.frag` / `outlineNative.frag` et un repli au-delà de quatre, ce qui dépasse une correction de revue, d'où la note ici et pas le code ; (b) côté gale, un retour **paresseux** (à l'appel de façade qui le demande, pas à la fermeture de chaque passe), qui ramène le compte au nombre de transitions réelles API vers façade et profite à tous les lots (ombres : +1 par cascade, silhouettes), sans toucher aux pixels. Rien n'a été changé dans le code de gale.
- **Cliquet** : `OpenGL.` 145 → **93**, `GlInterop.` **2**, caché 143 → **106** (plan ≈ 94 / 2). Le plan comptait ≈ 94 ; les deux qui restent sont les `getViewportSize` ci-dessus.
- **Parité des pixels.** scene-check : 4 scènes à **0 px**, hérité et natif (journaux : « the silhouettes / the effects of the post-process are drawn through the render API »), comptes entiers (8.7) ; dementia : 6 scènes à **0 px** (`REF_FUZZ=0 REF_MAX_PIXELS=0`). Aucune référence réenregistrée.
- **Éditeurs, à l'exécution.** Xvfb à lui (`-displayfd`), `-Dgale.debug=true`, `MESA_DEBUG=1`, les deux éditeurs. La carte de démarrage n'a aucun objet : un `main` de scratch (hors dépôts, dans le paquet de l'éditeur) pose un maillage (la tour de `sceneCheck`) par un fichier déclencheur lu au `periodicCall`, le sélectionne par `ToolObjectSelector`, le désélectionne, le resélectionne, le retire, avec une capture à chaque étape (7 par éditeur). **Avant (ege à `877b73c` + sonde) et après : 14 captures identiques, 0 px différent**, la sélection montre le contour noir et la teinte ; 0 erreur GL, 0 exception, le journal annonce le post-process par l'API dans les deux éditeurs.
- **Tests** (périphérique nul) : `PostProcessResourcesTest` (8 : la passe de silhouette et son état, les blocs aux offsets de la réflexion, un pipeline par disposition et topologie, un maillage non envoyé efface quand même, les trois effets dans la même passe de vue, un set par silhouette refait avec la génération, rien sans vue ni masque, un programme qui ne charge pas avec un avertissement par programme, nouveau périphérique et `release`), `TestEnginePostProcessPass` (3 : passes et cibles par entité et par vue, redimensionnement, effets éteints et entité retirée rendent la cible, vue sans `renderAhead` avec un avertissement, `release`) ; `EnvironementPassesTest` attend la nouvelle passe `AHEAD`. Suite d'ege : **281** tests verts (270 avant). ege installé ; `-o compile -Dexec.skip=true` d'eMapRender, eMapFactory, eMapFactoryZeroK et dementia verts, sans les modifier.
- **Revue du lot (2026-12-04, ege `b840ba6`).** (a) L'analyse des retours (3) est refaite ci-dessus. (b) **Aucun effet perdu en silence** : une vue dessinée sans passe ouverte (`env.render(…, null)` sans `ViewPass` sur le fil) avertit une fois, comme celle sans `renderAhead` (`EnginePostProcess.renderEffects`) ; l'appelant qui y tombait est `mapFactory/EgeScene.java:123` des échantillons, supprimé par R4.3i (Q-R4-5), et l'inventaire ne dit plus « tous appellent `renderShadowMaps` ». (c) **Cibles par rang, pas par composant** : `silhouette.<i>` sur la liste des entités montrées dans la frame (`EnginePostProcess.silhouetteName(int)`), plus de nom neuf par composant (survoler dans les éditeurs faisait une paire R8 + DEPTH24 de pleine taille, environ 10 Mo à 1080p, à chaque changement d'objet survolé, jetée par `destroyLater`) ; les rangs au-dessus du nombre montré retournent au pool au `renderAhead` suivant. Test : 50 entités survolées l'une après l'autre sur 50 frames, une cible, la même génération, aucun objet donné à `destroyLater` après la mise en route. (d) **Jamais de silhouette d'une autre frame** : l'engine note la frame où chaque (rang, vue) a été enregistré ; un effet ne lit que ce qui l'a été dans la frame de sa vue (une cible gardée jusqu'à 16 frames, ou faite sans sa passe : programme qui ne charge pas, vue sans pixel, pas de projection, restait lue, non initialisée sous Vulkan). (e) **Avertissements par vue** (ensemble de noms, pas un indicateur d'engine). Tests ajoutés (`TestEnginePostProcessFrames`, 8, périphérique nul d'un gale sans tête) : le survol, les cibles qui suivent le nombre montré, la silhouette non dessinée, la cible dont la passe n'a pas été enregistrée, deux vues, l'avertissement par vue, aucune passe ouverte, la vue historique (`SceneView.legacy` : projection et viewport de la façade, qui suit le viewport). Suite d'ege : **289** tests verts, ege installé ; cliquet inchangé (93 / 2 / 106) ; scene-check 4 scènes à 0 px (hérité et natif) ; dementia 6 scènes à 0 px ; éditeur eMapFactory (copie hors dépôt avec la sonde), objet sélectionné et survolé, 8 captures avant / après à 0 px, aucune erreur GL ni exception. Une jar d'ege construite avec `-Dexec.skip=true` ne dessine ni effet de post-process ni vue de débogage, sans repli (contrairement aux ombres de R4.3b) : dit dans `ege/CLAUDE.md`.
- **Méthode.** Les dépôts d'ege, des éditeurs et de dementia portaient des commits locaux (ewol à événements `onX`) qui ne se construisent pas contre l'ewol installé alors ; le travail et ses mesures ont été faits dans des clones de scratch à `origin/develop`, poussés depuis le clone avec la clé du dépôt, puis le dépôt principal remis à jour (`pull --rebase`). Les mesures des éditeurs sont refaites après le `rebase` sur l'ewol à événements.

### 8.9 R4.3g : le kit de labo d'ege sur l'API (2026-12-04, fait)

Commit ege : `b29df76` (code, shaders, tests, `CLAUDE.md`, cliquet), poussé après la décision de l'utilisateur (2026-12-04) : la parité n'est pas à 0 px (ci-dessous), et ces écarts sont acceptés. Rien changé dans gale (hors ce texte et `SHADER_LINT.md`, dont les lignes du labo et les totaux retirés à la main : les « Top issues » restent à régénérer), loader3d, dementia, eMapRender, les éditeurs, eFlora, eArchi, ewol.

- **Inventaire** (lecture seule). Utilisateurs du kit : `eFlora/lab` et `eArchi/lab` (par `LabApplication` / `LabView`, aucun appel du renderer), le labo d'armes de dementia (`dementia/.../lab/LabView`, ouvert par `tools/smoke.sh --lab=weapon`, jamais par un autre lancement). Aucun n'appelle `LabRenderer` ni les shaders `lab/` : le kit garde son API publique.
- **Une passe par rectangle de vue** : `ViewPass.open(rect, SKY)` (sous GL la passe lit le viewport et le scissor posés sur la façade et efface ; ailleurs elle efface elle-même). Les quatre vues sont quatre passes. `LabRenderer.prepare(device, frame)` (set 0, hors passe) précède ; `draw(pass, projection, vue, œil[, ombré])` enregistre le sol, l'opaque, le personnage, la surcouche opaque, le translucide, les lignes, les lignes dessus.
- **Shaders natifs** `lab/labLitNative.vert/.frag` (set 0 `gale:view_scene.glsl` et `ege:shadow/csm_view.glsl`, le soleil et l'œil dans le `Draw`, l'indicateur de grille en push constant du vertex) et `lab/labLineNative.vert/.frag` ; les quatre shaders hérités sont supprimés, sans repli sur la façade (un programme absent : une `ERROR`, pas de 3D). Quatre pipelines : lit (`LESS_WRITE`, opaque), lit translucide (testé, non écrit, `ALPHA`), lignes (`LESS_WRITE`, `ALPHA`), lignes dessus (`DepthState.OFF`, `ALPHA`).
- **Tampons** : un `GpuBuffer` par couche de chaque partie (rempli quand la partie arrive, `destroyLater` quand elle part) ; la surcouche passe par l'anneau de la frame, refaite à chaque dessin.
- **Ombres** : le contenu et le personnage sont lancés par un `Caster` interne qui répond `drawsThroughRenderApi()` ; `LabView` appelle `renderShadowMaps` avant chaque vue ombrée (les trois vues axiales sont sans ombre). Il n'y a plus de lanceur de la façade côté labo : restent dementia et eMapRender (R4.4, R4.5).
- **Reste sur la façade dans `LabView`** : la pile de matrices, le viewport et le scissor que la passe lit, `clearFacadeView`, le test de profondeur et la fonction de mélange rendus à ewol en fin de `onDraw`.
- **Cliquet** : `OpenGL.` 93 → **62**, `GlInterop.` **2**, caché 106 → **74** (le plan comptait ≈ 33 : 21 appels de `LabRenderer` et 10 de `LabView` s'en vont ; les 21 de `LabView` qui restent sont la pile de matrices, le viewport, le scissor et les drapeaux que la passe lit sous GL ou qu'ewol attend ensuite).
- **Retours à la façade** (sonde temporaire non commitée, `GlStateCache.shared().handBackCount()` à chaque `onDraw`, labo d'eFlora) : **4** par image (3 cascades + 1 vue), **7** en quatre vues (3 + 4 passes) : un retour par passe de l'API fermée, comme prévu en 3.7. Pas de mesure « avant » : l'ancien renderer ne passait pas par une passe pour la vue.
- **Parité des pixels : pas 0 px, et c'est l'arrondi de profondeur [0, 1] accepté (8.7).** Mesure exacte (un canal RGBA qui diffère, fuzz 0 ; l'heure murale de la boîte d'info masquée), l'ancien code (`origin/develop`) rejoué deux fois à 0 px d'écart avec lui-même (le filet est déterministe) :
  - labo d'armes de dementia (6 captures) : **0 px**, deux références.
  - dementia, 6 scènes (`REF_MAX_PIXELS=0 REF_FUZZ=0`) : **0 px** ; scene-check, hérité et natif, 4 scènes : **0 px**.
  - eFlora (7 captures) : 22 / 22 / 456 / 243 / 404 / 455 / 326 px (a, orbit, collision, four, nohuman, sketch, allshapes) ; eArchi (8 captures) : 166 / 378 / 166 / 170 / 166 / 170 / 1226 / 1306 px, au plus 232 niveaux.
  - **Cause** : `glClipControl(ZERO_TO_ONE)` d'une passe de l'API arrondit la profondeur autrement que la façade ; les surfaces coplanaires ou qui se coupent se départagent autrement. **Faux pour les contacts avec le sol** : c'est la coupe du sol par le plan proche (« Causes des écarts » ci-dessous). Preuve : en abaissant le sol de 1 m dans les deux versions (expérience hors dépôt), les captures `a` et `orbit` d'eFlora passent à **0 px** (le contact avec le sol était le seul écart) ; le reste est dans les volumes de collision translucides et leurs lignes (points le long de bandes verticales dans la coque) et dans les lignes posées sur le sol d'eArchi (points de 1 à 3 px alignés le long des arêtes au sol). Les pertes ne vont que dans un sens, **faux « aucun écart de couverture » (corrigé par la revue)** : aux contacts avec le sol, le nouveau code perd **toutes** les égalités de profondeur (eArchi 153 pixels sur 153, eFlora 13 sur 13), si bien que les lignes posées sur le sol au pied des murs deviennent pointillées (la façade les dessinait en `LESS`, sans décalage de polygone). Aucune autre différence de couleur ou de géométrie ; aucune référence de labo n'est commitée, donc **rien à réenregistrer** ; **acceptés par l'utilisateur le 2026-12-04** (même convention que 8.7 : la profondeur [0, 1] des passes de l'API, la même sous GL et Vulkan).
- **Revue (2026-12-04)** : levier essayé, **non gardé** : les lignes testées en `LEQUAL` (pipeline `ege.lab.lines`). Mesure exacte, même code de base (`b840ba6` avec le renommage d'ewol de `c9094ee`, ewol installé alors), deux passes par configuration, seules les captures égales d'une passe à l'autre comptées (le texte de FPS de la boîte d'info masqué ; sous charge, quelques captures isolées bougent d'une passe à l'autre : `sketch`, `orbit`, `spread`, `reach`, `roofless`, `edit`) : eFlora 1928 px (`LESS`) → **1928 px** (`LEQUAL`), eArchi 6652 px → **6652 px** ; `LESS` contre `LEQUAL` : **0 px** sur toutes les captures stables. Les lignes au sol restent pointillées : l'égalité n'est pas une égalité exacte des valeurs arrondies (la profondeur d'une ligne et celle d'un triangle ne s'interpolent pas de la même façon), `LEQUAL` n'y change rien ; un décalage de profondeur n'a pas été essayé (la façade n'en avait pas). Écart accepté inchangé.
- **Labo d'armes de dementia, rejoué à la revue** (dementia et ewol ayant bougé depuis) : 5 captures sur 6 à 0 px, la capture `c` à **18 px** (boîte 109 x 34 à 420, 335, au plus un bord du modèle) contre `b840ba6` + renommage d'ewol, avec l'ege d'avant comme d'après la revue (identiques entre eux) et à 0 px avec l'ege d'avant R4.3g sur ce dementia-ci : le « 0 px » de ce paragraphe ne tient plus pour `c`, c'est le même arrondi de profondeur ; non réenregistré, non corrigé.
- **Surcouche (grille d'édition d'eArchi, sol)** : captures `edit` et `edithover` du labo d'eArchi (touche `q` : « Edit plan », puis le pointeur sur la vue ; `edithover` ne montre pas de cellule survolée et égale `edit`), avant (`b840ba6` + renommage d'ewol) et après : **1452 px** chacune, au plus 74 niveaux, dans la grille (boîte 452 x 199 à 485, 89), identiques à chaque passe, `LEQUAL` ou non. Pas de mesure de la surcouche en eFlora (le labo n'en a pas). Rien modifié dans eArchi : le labo est piloté par ses touches.
- **Causes des écarts, enquête du 2026-12-04 (corrige les trois points précédents ; correctif ege `cdb04c1`).** Harnais hors dépôt : clones de scratch d'ege (`b840ba6` + renommage d'ewol, `origin/develop` et les candidats), une sonde temporaire (état GL au dessin du sol et des lignes, `glReadPixels` de la profondeur de la vue, modes « sol seul », « lignes seules », « tout sauf le sol »), un classpath figé (ege seul depuis l'arbre mesuré, copies d'ewol, de gale et des classes des labos et de dementia), deux passes par configuration, toutes les captures égales d'une passe à l'autre, l'heure de la boîte d'info masquée dans `a`.
  - **Labo d'armes : pas de renderer à lui.** `WeaponLab` est un `Lab` du kit, ouvert par `LabApplication.run` (`Dementia.java:57`) : ce sont `LabView` et `LabRenderer` d'ege qui le dessinent (le `lab/LabView` de dementia est le labo de carte). Le « 0 px » de R4.3g mesurait l'ancien code des deux côtés : `dementia/target/cp.txt` nomme les jars d'ege et d'ewol du dépôt Maven privé d'une autre session (`/tmp/claude-1000/s/…/repo`), encore d'avant R4.3g à ce moment-là ; le journal de la passe « après » charge `lab/labLine.vert`, que R4.3g supprime. La revue (classes d'ege en tête du classpath) a mesuré le bon code. Les **18 px** de `c` (vue de face, dans la bouche du laser) : deux faces confondues du modèle (couleurs 140,121,89 et 154,124,76), dont les profondeurs lues diffèrent de 1 à 2 unités des 24 bits ; elles s'échangent dans les deux sens (14 et 4 pixels) : c'est l'arrondi [0, 1] de 8.7, le sol est 3 000 m plus bas, hors de la vue. Rien à corriger dans ege.
  - **Contacts avec le sol : la profondeur du sol, pas les lignes.** Le pointillé au pied des murs d'eArchi n'est pas une ligne (la vue `a` n'a aucune primitive ligne) : c'est la dernière rangée de pixels des murs, que le sol recouvre. L'état GL au dessin du sol et des lignes est le même des deux côtés (`LESS`, écriture, pas de décalage de polygone, pas de clamp, pas de MSAA, 24 bits), seul `GL_CLIP_DEPTH_MODE` change. Profondeur lue, sol seul, vue `a` d'eArchi (942 x 760), comparée à la profondeur exacte du plan (calculée en double depuis les matrices) : façade **+0,3 à +4,8** unités (médiane +2,6, derrière le plan), API **−93 à −7** (médiane −50, jusqu'à −99, devant le plan), l'écart linéaire selon la rangée (−98 en haut de la vue, −6 en bas). Le reste de la scène : API − façade de −4 à +2 (l'arrondi de 8.7). Cause : le sol est un seul carré de 4 km (`GROUND_HALF`), le plan proche (0,1 m, lointain 100 km) le coupe ; le sommet de la coupe s'interpole en flottant entre des sommets à 2 km : son z (≈ 0) porte une erreur absolue de l'ordre de 1e-4, divisée par w = 0,1, et le plan de profondeur que le rasteriseur en tire la porte jusqu'aux pixels vus. Preuve : le même sol en 16 x 16 tuiles (250 m) tombe à ±3,5 unités du plan exact (64 x 64 : −4,6 à +3,0). La façade a le même mécanisme avec d'autres arrondis : +0 à +6, derrière le plan par chance, d'où ses murs gagnants. `LEQUAL` ne pouvait rien y faire.
  - **Candidats**, comptes exacts contre la base (eFlora 7 captures, eArchi 8 captures normales, eArchi `edit` + `edithover`, labo d'armes 6) ; avant : **1928 / 3748 / 2904 / 18** px.
    - Sol en 16 x 16 tuiles : 29 324 / 27 999 / 17 136 / 18. La profondeur est juste, mais la position du monde interpolée par de plus petits triangles s'arrondit autrement et les traits de la grille (`fwidth`) bougent d'un niveau sur des milliers de pixels. Rejeté (avec en plus un biais (1, 1) : 29 722 / 27 997 / 17 136, et `four` du labo d'armes à 808).
    - Conversion [0, 1] dans les shaders (`z = (z + w) * 0,5` dans `labLitNative.vert` et `labLineNative.vert`, le bloc `View` rendu en [-1, 1] au bit par une matrice dont `zeroToOne` redonne la projection) : l'erreur du sol change de signe, **+7 à +112** (derrière) ; 1978 (870 pixels corrigés, 920 ajoutés) / 2069 (4507 corrigés, 498 ajoutés) / 574 / 19. Rejeté : ajoute des écarts partout.
    - `DepthBias(1, 1)` sur un pipeline du sol : 2110 (187 corrigés, 369 ajoutés : `four` +198, `allshapes` +120) / 2540 (1208 corrigés, 0 ajouté) / 2904 / 18. Rejeté.
    - `DepthBias(−1, −1)` sur le pipeline des lignes testées : **0 px** de changement partout (sous GL, le décalage de polygone ne s'applique qu'aux polygones ; et la grille d'édition d'eArchi est en lignes dessus, `lineOnTop`, sans test de profondeur). Rejeté. « Même passe, même chemin de matrice » pour les lignes : c'est déjà le cas (même passe, même bloc `View` que le sol) ; rien à changer.
    - **Gardé : le sol écrit la profondeur de son plan** (`gl_FragDepth` dans `labLitNative.frag`, pour le sol seul : `clip = projection * (vue * position du monde interpolée)`, `clip.z / clip.w`, la profondeur [0, 1] de l'API sous GL comme sous Vulkan ; les autres triangles écrivent `gl_FragCoord.z`, inchangé) : sol à **−2,6 à +0,9** unités du plan exact ; **1801** (166 corrigés, 39 ajoutés) / **2546** (1202 corrigés, 0 ajouté) / 2904 / 18. Les pieds des murs reviennent (`a` d'eArchi 166 → 16 px, `a` d'eFlora 22 → 3). Les 39 ajoutés sont tous dans `allshapes` d'eFlora : des racines couchées sur le sol, à quelques unités du plan, que la façade (sol derrière de 0 à 6) cachait de justesse et que l'API (sol exact, contenu plus proche de 1 à 2 unités par l'arrondi [0, 1]) montre ; même classe que 8.7. Coût : un shader qui écrit la profondeur perd le test de profondeur précoce sur le pipeline éclairé du labo. **Gardé par l'utilisateur le 2026-12-04**, avec ses 39 pixels.
  - **Surcouche d'édition d'eArchi (1452 px par capture) : pas la grille ni le sol.** La grille est en lignes dessus (`ArchiEditMeshes`, `lineOnTop`) ; 1238 de ces pixels échangent deux violets (94,37,89 et 88,33,87) **dans les deux sens** (1019 et 219), sur des faces confondues de la surcouche translucide du bâtiment dans le quart libre : l'arrondi [0, 1] de 8.7 (le biais du sol n'y change rien ; la conversion dans les shaders les ramène à 287, mais ajoute ailleurs). Inchangé, **accepté par l'utilisateur le 2026-12-04**.
  - Vérifications avec le correctif : dementia, 6 scènes, **0 px** (`REF_MAX_PIXELS=0 REF_FUZZ=0`) ; labo d'armes : identique à `origin/develop` (les 18 px de `c`) ; scene-check, hérité et natif, 4 scènes à **0 px** ; suite d'ege : **301** tests verts ; ege poussé (`cdb04c1`) et installé depuis cet arbre.
- **Tests** : `LabRendererTest` (10 : périphérique nul, ordre des dessins et une passe, journal des pipelines et des push constants (contenu, translucide, lignes, lignes dessus ; drapeau de grille à 1 pour le sol seul, par un `RecordingFrame` du test), l'état de chaque couche, le bloc `Draw`, les tampons des parties, la surcouche dans l'anneau, le sol caché vu d'en dessous, nouveau périphérique et `release`, ni pixel ni programme) et `LabRendererShadowTest` (lanceur dans chaque cascade par l'API, vue dessinée avec ces cartes, quatre vues = quatre passes avec les ombres de la vue libre seule, renderer libéré sans lanceur) ; `ShaderAssemblerTest` ne compte plus le labo parmi les récepteurs hérités. Suite complète d'ege : **299 tests**, tous verts (289 avant), **301** après la revue. Compilations `-o compile -Dexec.skip=true` de eMapRender, eMapFactory, eMapFactoryZeroK, dementia, eFlora/lab, eArchi/lab : réussies, sans les modifier. ege installé depuis l'arbre commité.

- **Vérification de dementia refaite (2026-12-04)** : depuis 14 h 02, le `target/cp.txt` de la copie partagée de dementia (écrit par une autre session) prenait ege et ewol dans le dépôt Maven privé de cette session : les comparaisons de dementia de R4.3e à R4.3g ont tourné avec son ege, pas celui de ces lots. Refaite dans un clone de dementia (`1074170e`) au classpath construit sur `~/.m2` (ege `cdb04c1`) : les 6 scènes à **0 px**, compte exact. Règle pour la suite : construire le `cp.txt` de dementia dans un clone, ne jamais se fier à celui de la copie partagée.

### 8.10 R4.3h : le widget de scène par le graphe, ege sous Vulkan (2026-12-04, fait)

Commits : gale `f93ac44` (cube map), ege `8d19a5b` (vue de l'appelant, widget, chemins sans façade), ege `b83f2fe` (`scene-check.sh --backend vulkan`). Rien changé dans loader3d, dementia, les éditeurs, ewol, eMapRender, eArchi, esvg, eFlora.

- **La vue vient de l'appelant.** `Environement.renderAhead(SceneView)`, `render(delta, SceneView, passe)`, `renderAfter(delta, SceneView, passe)` (projection en [-1, 1] et rectangle de l'appelant) ; les surcharges héritées construisent `SceneView.legacy` comme avant. Pendant le dessin d'une vue, `getSceneView()` la rend, et `viewOf(nom, caméra)` la donne aux engines dont le `render(delta, caméra)` n'a pas de contexte (`EngineRender`, qui la passe aux composants par `RenderContext.getSceneView()`, `EnginePhysics`, `EngineSkybox`) quand la caméra est la sienne et qu'elle a une projection, sinon `SceneView.fromFacade` (insets de dementia, surcharges héritées). `ComponentRenderMeshWireframe` prend la projection et la caméra de cette vue (plus de pile de la façade).
- **Pont GL** (`Environement.bridgeToFacade`) : là où la façade tourne, la projection de la vue (si elle en a une) et sa caméra vont dans sa pile, pour `TransformRender` et les replis de la façade ; rien sous Vulkan. Il part avec la façade (R4.4 à R4.6).
- **`Ege3DSceneWidget`** : `sceneView()` (caméra `CAMERA`, projection du widget, rectangle), puis `renderAhead(vue)`, `ViewPass.open(rect)`, `render(vue)`, `onDrawScene()`, `renderAfter(vue)` (aucune passe `AFTER` aujourd'hui) ; la pile, le viewport, les effacements et le test de profondeur de la façade seulement là où elle tourne (ewol et `onDrawScene` dessinent par elle jusqu'à R4.2 et R4.6). Sans façade, la passe efface elle-même la profondeur de la vue.
- **Ce qui empêchait ege de dessiner sous Vulkan, levé** (trouvé en lançant les scènes, une par une) : (a) les engines lisaient la projection dans la façade et `Environement.render` faisait `setCameraMatrix` (ci-dessus) ; (b) `ShadowMapResources.init` faisait le programme hérité des lanceurs de la façade (`ResourceShader` lit `OpenGL.hasContext`, qui lève) et `CallerState` capturait l'état de la façade : sous Vulkan, ni l'un ni l'autre, et un lanceur qui dessine par la façade est sauté (un avertissement : il ne fait pas d'ombre) ; (c) `ResourceTextureCubeMap.load` de gale lisait `OpenGL.hasContext()` : le cube n'est plus envoyé d'un coup que là où la façade tourne, ailleurs à la mise à jour suivante des ressources, par le périphérique (gale `f93ac44`, test `NullDevice` `aCubeMapIsMadeWhereTheFacadeCannotRun` ; `vk-device-check.sh` et `render-api-check.sh --backend vulkan`, 1 et 4 échantillons : verts, 0 message de validation) ; `EngineSkybox` ne refuse plus le cube sous Vulkan ; (d) la scène `debug` de scene-check dessinait son fil de fer avec un programme hérité : jumeau natif `wireCheckNative`.
- **scene-check sous Vulkan : les 4 scènes tournent** (`materials`, `skybox`, `postprocess`, `debug`) : lavapipe seul (`VK_DRIVER_FILES`, couches implicites coupées, jamais `GALE_VK_ALLOW_GPU`), `-Dgale.window=headless` (aucun serveur X), programmes natifs. **0 message de validation** (validation de synchronisation comprise, de l'instance à sa destruction, compté par `scenecheck/ValidationLog` sur le journal de `VkDebugMessenger`, la note du chargeur sur les couches coupées à part) dans les 8 tirages sous `-Dgale.debug=true` (4 scènes × 1 et 4 échantillons). Avec et sans débogage : même image au pixel ; deux tirages : identiques ; refait sur l'arbre rebasé (lot 7) : mêmes comptes au pixel près.
- **Écarts contre la référence GL, 1 échantillon (la fenêtre GL de Xvfb en a 1), fuzz 0 : comparaison région par région** (revue du lot R4.3h ; `VULKAN_REGIONS_<scène>` = masques avec un plafond de pixels et de niveaux chacun, `VULKAN_REST_<scène>` = plafonds en histogramme hors des masques : N pixels à 1 niveau ou plus, puis à 2, 3, 6 et 11 ou plus ; chaque nombre est justifié dans le script). Les pixels à 2 niveaux ou plus sont plafonnés tels que mesurés, sans marge (un de plus est une différence nouvelle, pas une dérive) ; la masse à 1 niveau a environ 10 % de marge :
  - **Partout** : environ 300 pixels à 1 niveau, épars (texels que les deux pilotes filtrent à un niveau près), et une poignée de pixels isolés de 2 à 10 niveaux sur les fentes de la texture du sol. Le pixel à 10 niveaux de `materials` et de `postprocess` est en (606, 348) (et non en (591, 352)) : le pixel Vulkan a exactement la couleur de son voisin de gauche (141, 107, 69), celui d'OpenGL celle de son voisin de droite (144, 114, 79) ; la coordonnée de texture tombe sur la limite d'un texel et les pilotes prennent le texel de l'un ou l'autre côté, ces deux texels étant à 10 niveaux. Ce n'est pas une ombre (les trois canaux ne changent pas dans le même rapport, et 4 pixels à 2 niveaux ou plus subsistent dans `debug` sans aucun lanceur d'ombre).
  - `materials` **341 / 10** (336 à 1, 3 à 2, 1 à 3, 1 à 10), sans masque, hors masque 375 / 5 / 2 / 1 / 0 ; `postprocess` **291 / 10** (289 à 1, 1 à 3, 1 à 10), sans masque, 320 / 2 / 2 / 1 / 0.
  - `skybox` **843 / 4** : 755 dans la bande du ciel (y < 90, 1 niveau au plus : texels du bord des faces du cube, que Vulkan filtre toujours à travers les faces et GL jamais, `GL_TEXTURE_CUBE_MAP_SEAMLESS` n'étant jamais activé) = masque de 830 pixels et 2 niveaux ; 88 sur le sol dont 4 de 2 à 4 niveaux (fentes) ; hors masque 100 / 4 / 2 / 0 / 0.
  - `debug` **2279 / 221** : 1049 sur les lignes (grille rouge, fil de fer magenta, ligne de débogage jaune : lignes d'un pixel dont les règles de tracé diffèrent ; la ligne proche de la grille tombe sur la rangée 277 sous Vulkan et 278 sous OpenGL, les fils de fer gagnent ou perdent des pixels isolés ; le masque = les pixels de ces couleurs exactes dans l'une ou l'autre image et leurs voisins, 1150 pixels, 255 niveaux ; une ligne absente donnerait environ 7000 pixels) ; 46 dans la vignette de la première carte d'ombre (350,0)-(949,529) (au plus 18 niveaux, masque 55 / 22) ; 869 dans quatre bandes d'ombre sur le sol (au plus 18 niveaux, quatre rectangles, masque 960 / 20) ; 315 ailleurs dont 12 de 2 à 10 niveaux (fentes du sol et 8 échantillons isolés des mêmes ombres fines) : 345 / 12 / 10 / 8 / 0.
  - **Cause des bandes d'ombre de `debug`, prouvée** (ce qui remplace « attribuée, non prouvée » ; mesure par relecture des trois cartes d'ombre des deux pilotes, la profondeur échantillonnée dans une cible R32F puisque gale refuse la relecture d'une texture de profondeur, et par ablation) : ce sont les ombres de **la grille de lignes de la scène `debug`**, un maillage de lignes que `EngineShadow` envoie dans les cartes comme tout maillage d'entité. La rastérisation des lignes (choix du texel, profondeur sur la largeur de la ligne) diffère entre llvmpipe GL et lavapipe, donc la carte diffère en quelques texels fins (une ligne d'un texel), et la ligne d'ombre qui en résulte au sol bouge d'un échantillon PCF. Preuve : avec la grille retirée des lanceurs, aucun texel des trois cartes n'est à plus de 4 unités d'un tampon de 24 bits d'un pilote à l'autre (cascade 0 : 48,5 % des texels à une unité d'écart, l'arrondi du D24, inoffensif ; 4373 à 2 ou plus, au plus 4) et aucune bande ne subsiste ; avec la grille, 529, 234 et 94 texels des cascades 0, 1, 2 sont à 64 unités ou plus, tous sur les lignes. Les cubes, le sol et la tour projettent donc la même ombre aux deux pilotes. La vignette est la carte de la cascade 0 : ses 46 pixels différents sont les lignes de la grille dans cette carte (mesuré : les texels de la cascade 0 à 64 unités ou plus sont sur les lignes) ; qu'elle ne montre l'écart qu'au bas de la tour, là où les lignes sortent de la profondeur du sol, est lu sur l'image, non mesuré texel par texel. Aucune correction côté ege : c'est la règle de rastérisation des lignes, et l'image GL de référence ne se réenregistre pas.
  - **4 échantillons contre 1** (`VULKAN_4_SAMPLES`, au plus / au moins) : `materials` 1335 / 142 mesuré, plafond 1400 / 147, au moins 667 ; `skybox` 1071 / 70, 1130 / 75, 535 ; `postprocess` 971 / 73, 1020 / 78, 485 ; `debug` 11058 / 202, 11620 / 207, 5529 : les bords résolus. Le plancher (la moitié du compte mesuré) fait échouer une fenêtre qui n'a pas eu ses 4 échantillons (elle dessinerait l'image à 1 échantillon, à 0 pixel). Gale n'écrit aucune ligne sur le nombre d'échantillons de la fenêtre : `SceneCheckApplication` écrit `scene-check-run: SAMPLES=` (`window().samples()`) et le script exige la ligne.
  - **Ressources lues par un autre fil** : `ResourceTextureCubeMap` (gale) publie sa texture avant que les six faces soient envoyées ; elle ne se lit que depuis le fil de rendu (celui qui l'a mise à jour), jamais d'un autre fil. Non modifié ici.
  - D24 contre D32F, attendu en §5.1 : lavapipe a `D24` (aucune substitution annoncée par `VkCapabilities`).
- **Toujours pas sous Vulkan** (inchangé, §3.9) : `Ege3DSceneWidget` et les labos vivent dans des fenêtres ewol (R4.2 ; le labo interactif aussi S1) ; les éditeurs restent AWT + GL par décision ; dementia attend R4.2, R4.4 (eMapRender), R4.5 (ses dessins par la façade et ses shaders hérités) et S1 (R6.10). `TransformRender` (le repli des composants) et les lanceurs de la façade restent GL.
- **Cliquet** : `OpenGL.` 62 → **61**, `GlInterop.` **2**, caché 74 → **73** (l'estimation de ≈ 27 comptait le côté façade de `ViewPass` et l'état rendu à ewol : ils attendent R4.2 ; le widget garde ses appels derrière `facadeUsable()`, le pont GL en garde 2).
- **Parité GL** (compte exact, fuzz 0). Mesurée d'abord sur la base du lot 6 d'ewol (ege `2c1c099`), puis refaite sur l'arbre poussé, rebasé sur ege `3d7b715` (lot 7 d'ewol, poussé par une autre session pendant le lot ; le rebasage ne touchait que le contexte de `CLAUDE.md`).
  - scene-check, hérité et natif, 4 scènes : **0 px** (sur les deux bases).
  - dementia, 6 scènes : **0 px** (clone `06518dee`, `cp.txt` construit sur `~/.m2`, le jar d'ege remplacé par les classes de ce lot ; puis clone `b1278a63`, ege installé depuis l'arbre poussé : **0 px** aussi).
  - éditeurs (Xvfb à moi, `-Dgale.debug=true`, la carte de démonstration, les 4 modes de vue, un objet posé, sélectionné, vu en pente + fil de fer et en fil de fer, désélectionné, retiré ; harnais hors dépôt `ScriptedEditor` adapté à `Ewol.every`) : eMapFactory et eMapFactoryZeroK, 11 captures chacun, avant (ege d'`origin/develop`) contre après : **0 px** sur les 22, aucune erreur GL ni exception ; sur la base du lot 7 (ege `3d7b715` contre l'arbre poussé, éditeurs `01e9052` et `4c3163d`) : **0 px** sur les 22 aussi.
  - labos (lot 6, harnais de R4.3g refait sur des clones, l'ewol de `30142ba` épinglé par un dépôt Maven privé en tête, `-Dmaven.repo.local.tail=~/.m2/repository`, sans toucher `~/.m2`) : eFlora 7, eArchi 11, labo d'armes de dementia 6 captures : **0 px** sur les 24, l'heure murale de la boîte d'info masquée dans `a` d'eFlora et d'eArchi (elle seule différait), aucune exception.
- **Environnement** : à 23 h 37 une autre session a installé dans `~/.m2` l'ewol et l'ege du lot 7 (`IllegalAccessError` de `LabView` sur `Widget.propertyCanFocus` pour un ege du lot 6) : les mesures du lot 6 faites après ont été refaites avec l'ewol épinglé ci-dessus ; aucun jar de `~/.m2` n'a été écrit par ce lot hors gale `f93ac44` et ege (arbre poussé).
- **Tests** : `EnvironementPassesTest` (la vue donnée atteint engines et composants ; sous Vulkan la façade n'est jamais appelée ; surcharge héritée : projection de la façade), `TestEngineSkyboxPass` (sous Vulkan le cube est fait par le périphérique et le ciel dessiné avec la projection de la vue, sans avertissement). Suite d'ege : **302** tests verts (301 + 1), sur l'arbre rebasé. Compilations `-o compile -Dexec.skip=true` contre l'ege installé : eMapRender, eMapFactory, eMapFactoryZeroK, dementia, eArchi/lab vertes ; eFlora/lab ne compile pas par Maven quel que soit l'ege (le jar d'eflora de `~/.m2`, du 2026-12-03, n'a pas `stylized.Condition`) : compilé par `javac` contre le cœur de son clone et l'ege installé, vert.
