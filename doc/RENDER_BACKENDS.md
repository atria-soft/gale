# Plan : un rendu modulaire, OpenGL et Vulkan (et d'autres)

Date : 2026-12-02. Étude en lecture seule de tous les modules qui touchent au GPU : gale, ewol, esvg,
ewolmaterialdesign, ege, loader3d, ephysics, eMapRender, eMapFactory, eMapFactoryZeroK, eFlora, eArchi, dementia.

## 0. Verdict en bref

- Aujourd'hui, **tout le rendu parle OpenGL directement** : `gale.backend3d.OpenGL` est une façade statique
  globale (drapeaux différés, pile de matrices, « programme courant » implicite, identifiants `int`, enums GL
  en paramètres) et **environ 40 fichiers hors de gale importent `org.lwjgl`** (ege 16, dementia 14, ewol 2,
  eMapFactory* 2). Environ 110 fichiers appellent `OpenGL.*`.
- La bonne nouvelle : le rendu est **simple côté fonctionnalités**. Aucun compute, geometry ou tessellation
  shader, aucun UBO/SSBO, aucun instancing, aucun `glReadPixels`, aucune requête GPU. Les seules choses
  « avancées » : FBO (post-process, ombres, brouillard avec MSAA + blit), `sampler2DShadow`, cubemap du ciel,
  polygon offset, blend constant, wireframe. Tout cela a un équivalent direct en Vulkan.
- esvg, etk, eArchi, eFlora, ephysics : **rien à porter** (CPU seul). loader3d passe déjà par les ressources
  gale.
- Recommandation : **ne pas écrire Vulkan tout de suite**. D'abord sceller OpenGL derrière gale, puis introduire
  une couche d'abstraction (RHI, *render hardware interface*) dont OpenGL est la première implémentation,
  migrer les appelants module par module, et seulement ensuite écrire le backend Vulkan. Chaque étape garde
  le jeu jouable en OpenGL, sans big bang. **Cible finale : Vulkan par défaut, OpenGL en repli de
  compatibilité** (R6bis) ; l'API est taillée sur le modèle de Vulkan, que GL émule.
- La modularité se joue sur **deux axes indépendants** : la fenêtre (AWT, GLFW) et le rendu (OpenGL, Vulkan,
  null). Le backend `null` (rendu muet, comme `-Dorchestra.backend=null` pour le son) sert tout de suite aux
  tests sans écran.

## 1. État des lieux

### 1.1 gale (la couche à transformer)

| Sujet | Aujourd'hui | Problème pour Vulkan |
|---|---|---|
| Façade `OpenGL` | statique, globale ; `enable/disable` posent des drapeaux appliqués par `updateAllFlags()` dans `drawArrays/drawElements` (`OpenGL.java:593-619`) | l'état doit être figé dans un *pipeline* créé à l'avance |
| Programme courant | `programUse` mémorise `programId` ; `activeTexture` ne fait rien sans programme (`OpenGL.java:272-279`) | couplage caché ; Vulkan lie tout explicitement dans une commande |
| Uniforms | recherche par nom (`glGetUniformLocation`, `ResourceProgram.java:257`), une trentaine de `programLoadUniform*` | Vulkan veut des *descriptor sets* et des *push constants*, à disposition fixe |
| Attributs | liés par nom avant l'édition de liens : `in_position`, `in_extureCoords` (sic), `in_normal`, `in_colors` (`ResourceProgram.java:919-923`) ; VAO à 4 emplacements fixes (`ResourceVirtualArrayObject.java:25-28`) | il faut une description de sommets explicite |
| Textures | RGB/RGBA 8 bits codés en dur, paramètres en dur (`ResourceTexture.java:218-242`) | RGB8 est mal pris en charge en Vulkan ; pas de formats profondeur, flottants ni sRGB |
| Cibles de rendu | FBO bruts via la façade (`OpenGL.java:508-555`), pas de classe ressource | *render pass* / *dynamic rendering*, transitions de layout |
| Identifiants | tous des `int` publics (`getRendererId`, `getOpenGlId`, `getGLID`) | un handle doit être un objet opaque |
| Contexte | `Gale.run` crée **en dur** `ContextLWJGLAWT` (`Gale.java:50`) : JFrame + `AWTGLCanvas`, MSAA 4, vsync coupée ; le GL tourne sur l'EDT Swing | aucune fabrique, aucun choix de backend |
| Cycle de vie | `ResourceManager.updateContext()` sur le thread GL, rechargement après perte de contexte | réutilisable ; il faut ajouter la destruction différée (une ressource en vol ne peut pas être détruite) |
| Synchro | `glGetError` après presque chaque appel, `finish()`/`glFlush` | à remplacer par les couches de validation |

### 1.2 Appelants

- **ewol** : un VBO dynamique par couche de *compositing*, réuploadé à chaque `flush()` ; uniforms par nom
  (`TextBase.java:378-383`) ; clipping **par viewport** (jamais `glScissor`) ; blend et profondeur basculés à
  chaque dessin dans une dizaine de fichiers ; deux `glFinish()` (`Widget.java:1007`, `Popover.java:442`).
  16 shaders, dont une partie en `#version 400 core` et une partie **sans `#version`** (dialecte
  `#ifdef GL_ES`). (Les shaders morts `theme/shape/round/*` ont été supprimés.)
- **ege** : passes dans l'ordre de la liste d'engines (`Environement.java:78-93`) : ombres (un FBO profondeur
  par cascade, `ShadowMapResources.java`), skybox (`glDepthFunc`), rendu, post-process (chaîne d'effets,
  `PostProcessResources.java:148-244`), GUI. Pas de frame graph, état restauré à la main. Un **ancien moteur**
  (`renderEngine/`, `guis/`, `entities/`, `terrains/`, fenêtre GLFW) est encore compilé et n'est plus utilisé
  que par `samples/.../oldTest`. 24 shaders (+16 dans les samples).
- **loader3d** : positions/UV/normales en tableaux séparés, indices `int`, matériaux via `ResourceProgram` et
  `ResourceTexture2`. Squelette et poids d'os présents mais aucun shader de skinning.
- **eMapRender** : chunks de terrain en VAO, jusqu'à 8 lumières par chunk, ombres d'ege. 10 shaders.
- **dementia** : 19 shaders, 14 fichiers en GL brut. Pires cas, par ordre :
  1. `render/fog/SceneTarget.java` + `FogRenderer.java` : FBO, renderbuffer multisample, blit, `glDepthFunc`.
  2. `render/inset/InsetRenderer.java` : 41 appels gale, plus sauvegarde/restauration d'état brute
     (`:206-222`) et blend constant.
  3. `render/TreeRenderer.java`, `LitMeshRenderer.java` : VBO/VAO et upload de texture bruts.
  4. `scene/GameSceneWidget.java` : **lit** `GL_FRAMEBUFFER_BINDING` et le viewport pour savoir dans quelle
     passe il est (`:474, :619, :630`).
  5. `render/CombatRenderer.java` : polygon offset (décalques) et blend constant.
  6. `SkyRenderer`, `TreeShadowCaster`, `ObstacleRenderer`, `GlPrograms`, `HeightFieldTexture`, `lab/LabPainter`.
- **eMapFactory, eMapFactoryZeroK** : un `glPolygonMode` pour le fil de fer, trivial.

### 1.3 Conventions à surveiller

- `etk.Matrix4f.createMatrixOrtho/Perspective` produisent une profondeur NDC en **[-1, 1]** (convention GL) ;
  Vulkan attend **[0, 1]** et un Y d'écran vers le bas. Le picking d'`ege/camera/ProjectionPerspective.java:45-51`
  suppose [-1, 1].
- Plan proche 0,1, plan lointain 100 000 : une précision de profondeur médiocre, que le Z inversé (*reversed-Z*,
  qui demande [0, 1]) corrigerait au passage.

## 2. Architecture cible

```
                  ┌──────────────────────────────────────────────────┐
 applications     │ dementia · eMapFactory · eMapFactoryZeroK         │
                  ├──────────────────────────────────────────────────┤
 moteurs          │ ewol (UI)   ege (scène, passes)   eMapRender      │
                  ├──────────────────────────────────────────────────┤
 gale  (API)      │ Window · RenderDevice · CommandEncoder · handles  │  ← aucun org.lwjgl ici
                  ├────────────────┬────────────────┬────────────────┤
 backends rendu   │ gale-gl        │ gale-vk        │ gale-null      │  (+ plus tard gale-gles, …)
                  ├────────────────┴───────┬────────┴────────────────┤
 backends fenêtre │ AWT (Swing, éditeurs)  │ GLFW (jeu)              │
                  └────────────────────────┴─────────────────────────┘
```

Choix par propriétés, comme pour le son : `-Dgale.backend=gl|vulkan|null` et `-Dgale.window=awt|glfw`,
découverts par `ServiceLoader`. Le jeu choisit un défaut, la ligne de commande le remplace, un échec
d'initialisation Vulkan retombe sur GL avec un avertissement dans le journal.

### 2.1 L'API (paquet `org.atriasoft.gale.render`)

Ce qui sort de la façade `OpenGL` et remplace les `int` :

| Notion | Rôle | GL | Vulkan |
|---|---|---|---|
| `RenderDevice` | fabrique les objets, capacités (`supportsWireframe`, MSAA max…) | contexte courant | `VkDevice` + VMA |
| `GpuBuffer` (vertex, index, uniform ; statique ou dynamique) | handle opaque | VBO / UBO | `VkBuffer` + staging |
| `GpuTexture` + `TextureFormat` (RGBA8, RGBA8_SRGB, R8, R32F, D24S8, D32F…) | 2D, cube, cible de rendu, profondeur comparable | texture GL | `VkImage` + vue |
| `Sampler` (filtres, wrap, compare op) | séparé de la texture | sampler object | `VkSampler` |
| `VertexLayout` | attributs, formats, emplacements, pas | VAO | *vertex input state* |
| `ShaderProgram` | SPIR-V + réflexion | GLSL recompilé (§2.2) | `VkShaderModule` |
| `PipelineState` (immuable) | blend, test/écriture/fonction de profondeur, cull, fil de fer, depth bias, masque couleur, topologie | diff appliqué avec cache d'état | `VkPipeline` dans un cache haché |
| `RenderPassDesc` | attachements, load/store, MSAA + résolution | FBO + `glBlitFramebuffer` | *dynamic rendering* (Vulkan 1.3) |
| `CommandEncoder` | `beginPass`, `setPipeline`, `bindVertexBuffers`, `bindResources`, `pushConstants`, `setViewport`, `setScissor`, `setBlendConstant`, `draw`, `drawIndexed`, `endPass` | exécution immédiate | *command buffer* |
| `Frame` | début/fin de frame, frames en vol (2), anneau d'upload transitoire | — | fences, sémaphores, swapchain |

Règles qui en découlent :

- **plus d'état global** : l'état vit dans `PipelineState` ou dans l'état dynamique (viewport, scissor, blend
  constant) d'un `CommandEncoder` ; plus de `updateAllFlags()`, plus de lecture d'état GL (`glGetInteger`) ;
- **la pile de matrices quitte gale** : c'est du calcul CPU, elle va dans un `RenderContext` côté ewol/ege, et
  les matrices partent en *push constants* (par dessin) ou en UBO (par frame : caméra, lumières, ombres) ;
- **destruction différée** : `ResourceManager` libère un objet GPU seulement quand les frames qui l'utilisaient
  sont finies (no-op en GL, indispensable en Vulkan) ;
- **conventions unifiées** : profondeur [0, 1] partout (GL ≥ 4.5 : `glClipControl(GL_LOWER_LEFT,
  GL_ZERO_TO_ONE)`), Y retourné en Vulkan par viewport de hauteur négative ; `etk` gagne des projections
  « [0, 1] » et le Z inversé devient possible.

### 2.2 Les shaders

- Une **seule source** : GLSL 450 « à la Vulkan » (`layout(set, binding)`, blocs uniformes, `push_constant`).
- Compilation en **SPIR-V** avec `lwjgl-shaderc`, **réflexion** avec `lwjgl-spvc` (SPIRV-Cross) : c'est elle
  qui donne la disposition des uniformes et des attributs, plus aucune recherche par nom à l'exécution.
- Backend GL : SPIRV-Cross régénère du GLSL 4.10 (ou 3.00 es plus tard) à partir du SPIR-V. Plus portable que
  `GL_ARB_gl_spirv` (absent de macOS, inégal selon les pilotes).
- Les SPIR-V sont mis en cache (empreinte de la source) ; compilation à l'exécution au début, à la
  construction (plugin Maven ou `exec`) quand le jeu de shaders est stable.
- Environ 90 shaders à migrer (ewol 35, ege 24, dementia 19, eMapRender 10, eMapFactory* 4, plus 16 dans les
  samples d'ege). La plupart sont petits ; les vrais changements : `sampler2DShadow` (sampler avec compare op),
  tableaux de shadow samplers, uniforms regroupés en blocs.

## 3. Plan par lots

Chaque lot garde le jeu jouable en OpenGL et se termine par un commit par module touché. Un lot ne démarre
qu'une fois le précédent fusionné, sauf mention.

### R0 : nettoyer et poser les filets (petit)

> **Fait le 2026-12-02.** Ancien moteur d'ege supprimé (ege `cd25493`, reste `toolbox/Maths.java`, utilisé par
> deux samples `mapFactory` : à brancher sur etk puis supprimer). Capture : `OpenGL.readPixels` + `FrameCapture`
> (gale `7fe78d9`, `b04e6e8`), `--capture` et `tools/reference-images.sh` dans dementia (`738c50ae`, `4c967a48`,
> `283a2f7d`) : 4 scènes (`village_day`, `night_fog`, `menu`, `range`), identiques au pixel près d'un tirage à
> l'autre sous Xvfb/llvmpipe. Test cliquet `LwjglImportRatchetTest` dans ege (7), dementia (13), eMapFactory (1),
> eMapFactoryZeroK (1), ewol, eMapRender et loader3d (0). Limites : pas de décalque de combat visible, brouillard
> discret dans `night_fog` (caméra haute).

1. Supprimer l'ancien moteur d'ege (`renderEngine/`, `guis/`, `entities/`, `terrains/`, `samples/.../oldTest`),
   après vérification qu'il ne sert plus. Une fenêtre GLFW et 7 fichiers GL bruts de moins.
2. ewol : les `glFinish` et les shaders de thème morts sont **déjà traités** par le chantier en cours de
   refonte d'ewol (lot 1) ; R0 attend sa fusion au lieu de toucher les mêmes fichiers.
3. **Capture d'image de référence** : `gale` gagne une lecture du framebuffer (`readPixels` → `BufferedImage`)
   et dementia une option qui rend une scène déterministe (seed, caméra et heure fixes), l'enregistre en PNG et
   quitte. Quelques scènes (village de jour, nuit + brouillard, combat, menu ewol) sous Xvfb, comparées avec une
   tolérance. C'est **le** filet de toute la suite : avant/après chaque lot, puis GL contre Vulkan.
4. Un test « cliquet » dans chaque module qui compte les `import org.lwjgl` hors de gale et échoue si le
   nombre augmente.

### R1 : sceller OpenGL dans gale (moyen)

> **Fait le 2026-12-02.** Plus aucun `org.lwjgl` hors de gale : les listes de `LwjglImportRatchetTest` sont vides
> dans les 7 modules. gale suit l'état GL (framebuffers, viewport, scissor, blend, profondeur, polygon offset/mode,
> drapeaux demandés et appliqués, unité de texture active et texture par unité) au lieu de le relire par `glGet`,
> offre `StateScope`, `VertexArray` (disposition de sommets libre), blit, multisample et `TextureFormat`
> (gale `4959e6e`, puis correctifs de relecture `0b4da32`…`3d4e01f`) ; ege `db367d0`, dementia `36dbf447`,
> eMapFactory `2142032`, eMapFactoryZeroK `71ed879`. Images de référence : 5 scènes à 0 pixel d'écart, dont la
> nouvelle `range_impacts` (effets translucides au blend constant) ; `menu` réenregistrée après un décalage d'un
> pixel du titre venu d'ewol. Non couvert par les images : décalques au polygon offset, lab d'ege, fil de fer.

Objectif : **zéro `org.lwjgl` hors de gale**, sans changer de modèle.

- Ajouter à la façade ce qui manque : blit de framebuffer, renderbuffer multisample, `polygonOffset`,
  `blendColor`, `scissor`, `polygonMode`, `depthFunc`, upload de texture R32F/profondeur.
- Remplacer les lectures d'état (`GameSceneWidget`, `InsetRenderer`, `SkyRenderer`, `FogRenderer`,
  `ShadowMapResources`) par un suivi d'état de gale (`OpenGL.currentFramebuffer()`, un `try (StateScope s = …)`
  qui restaure ce qu'il a changé).
- Porter les VBO/VAO bruts de `TreeRenderer`, `LitMeshRenderer`, `TreeShadowCaster`, `ObstacleRenderer`,
  `GuiRenderer`, `LabRenderer` sur `ResourceVirtualArrayObject`.
- Ordre : ege, puis dementia, puis eMapFactory* (un commit par module).

> **Partie a faite le 2026-12-02** (gale `4959e6e`, ege, eMapFactory, eMapFactoryZeroK : plus aucun `org.lwjgl`).
> gale suit l'état qu'il pose (`GlState`, `OpenGL.saveState()` / `captureState()` / `restoreState()`), expose des
> énumérations (`BlendFactor`, `CompareFunc`, `PolygonMode`, `TextureFormat`, `FramebufferAttachment`, `ColorBuffer`)
> et `VertexArray` (disposition entrelacée libre) : voir `doc/API.md`. Reste dementia (13 fichiers).

### R2 : l'API et le backend GL (gros, le cœur)

> **Fait le 2026-12-08 (R4.6h, `RENDER_R4_EDITORS.md` §7)** : la façade `OpenGL` (`backend3d`), `GlInterop`, `FacadeMode`, la restitution de
> l'état et les ressources héritées (`ResourceProgram`, `ResourceShader`, `ResourceTexture`, `ResourceVirtualBufferObject`,
> `ResourceColored3DObject`, `VertexArray`) sont **supprimées** ; `org.lwjgl` n'apparaît plus que dans `render.gl` (cliquet) ; chaque
> `FacadeRatchetTest` est devenu un `FacadeBanTest`. Ce qui suit décrit la façade au présent : c'est l'état de l'époque, gardé comme historique.
> **Conception détaillée : `doc/RENDER_API.md`** (2026-12-02, à relire avant tout code ; questions Q1-Q5 en §9).

> **Fait le 2026-12-03** (lots R2.1 à R2.10 de `RENDER_API.md` §8, avec la chaîne de shaders de R3 ; les 5 scènes de référence
> sont restées à 0 pixel d'écart après chaque lot). **Ce qui existe** : `render` (l'API : périphérique, buffers, textures,
> samplers, pipelines immuables, sets 0/1/2 + push constants, frames, passes, encodeurs, destruction différée, validation commune),
> `render.gl` (`GlDevice`, `GlStateCache` partagé avec la façade, anneau persistant, `GlInterop`), `render.nil` (`NullDevice`, qui
> lit la réflexion des programmes natifs), `render.shader` (`ShaderBuild`, `ShaderCheck` : `glslc` + `spirv-cross`, sorties dans
> `target/`), `window` (`WindowBackend`, `awt`, `headless`) et `context.WindowContext`, le tout trouvé par `ServiceLoader` et choisi
> par `-Dgale.backend` / `-Dgale.window` ; les ressources de gale sont des enveloppes sur les objets du périphérique (requis :
> OpenGL 4.5) ; la façade `OpenGL` est `@Deprecated`, ne fait rien sous null, lève sous Vulkan, et ses usages sont comptés par un
> `FacadeRatchetTest` dans 7 modules ; `tools/gl-device-check.sh` et `tools/render-api-check.sh` vérifient le backend GL. Premier
> appelant réel : le ciel de dementia (R2.9), puis la passe d'une vue (`ViewPass`, « R4 pré-pilote »).
> **Écarts avec la liste ci-dessous** : la façade n'est **pas réécrite par-dessus l'API** (Q1 : elle reste à côté, amincie, et les deux
> écrivent un seul suivi d'état, avec une restitution à la façade, `RENDER_API.md` §4) ; `CommandEncoder` est devenu `Frame` +
> `RenderPassEncoder` ; le set 2 (bloc par dessin) s'ajoute à la convention ; la profondeur [0, 1] se bascule par dessin
> (`glClipControl` dans l'état appliqué), pas par un commit global ; `ContextLWJGLAWT` est supprimé ; `GlSurface` / `VulkanSurface`
> attendent S1 et R6 (`RenderSurface` à la place).
> **De quoi partent R3 à R7** : R3 n'est plus un lot, il reste le **portage des shaders** avec leurs appelants (lint : `SHADER_LINT.md`).
> R4 part des pilotes de `RENDER_API.md` §8 (ege ombres, ewol `CompositingDrawing`, dementia `SceneTarget` + `FogRenderer`, eMapFactory
> fil de fer) ; les plafonds des cliquets ne font que baisser, et le cliquet LWJGL de `render` / `window` / `context` tient la couture
> pour R5 (modules : `render.gl` est déjà le seul paquet de `render` à toucher LWJGL). R6 remplit le contrat (`RenderApi.VULKAN`,
> capacités, `RenderSurface`, la profondeur [0, 1] de l'API, les push constants et sets déjà conformes à Vulkan) et se compare
> au `api.rgba` d'un passage GL. R7 ajoute un `RenderBackendProvider` et un `WindowBackendProvider`.

- Créer `org.atriasoft.gale.render` (§2.1) et son implémentation GL `org.atriasoft.gale.render.gl`.
- Introduire `TextureFormat`, `VertexLayout`, `PipelineState`, `RenderPassDesc`, `CommandEncoder`, les handles
  objets. Les `Resource*` existants deviennent des enveloppes sur ces handles (leurs `getRendererId()` sont
  dépréciés).
- **Réécrire la façade `OpenGL` par-dessus l'API** (couche de compatibilité, `@Deprecated`) : tout le code
  existant continue de tourner, et les appelants migrent à leur rythme.
- Séparer la fenêtre : interface `WindowBackend` ; `ContextLWJGLAWT` devient `AwtWindow` + le backend GL.
  `Gale.run` passe par la fabrique.
- Backend `null` : un `RenderDevice` qui accepte tout et ne dessine rien. Les tests de dementia qui ont
  besoin de gale n'ont plus besoin d'écran.

### R3 : la chaîne de shaders (moyen, peut avancer en parallèle de R2)

- `ShaderCompiler` (shaderc + spvc), cache SPIR-V, réflexion → `ShaderProgram`.
- Convention de nommage des blocs : `set 0` = frame (caméra, lumières, ombres, brouillard), `set 1` = matériau
  (textures, couleurs), push constants = par dessin (matrice modèle, couleur).
- Migrer les shaders module par module, en même temps que leurs appelants (R4) ; GL lit le GLSL régénéré.
- Basculer la profondeur en [0, 1] (`glClipControl` + projections etk + picking d'ege) en un commit dédié,
  validé par les images de référence.

### R4 : migrer les appelants (gros, découpable en sous-lots parallèles)

> **Pilote 1 fait le 2026-12-03** (ege, cartes d'ombre : `RENDER_API.md` §8, « Pilote 1, faits ») : cibles et passes
> profondeur seule sur l'API, lanceurs encore par la façade (donc biais et [-1, 1] de la façade), récepteurs par
> `GlInterop.glName` ; les ombres sont dessinées avant la passe de la vue.
> **Pilote 4 fait le 2026-12-03** (eMapFactory et ZeroK, fil de fer : `RENDER_API.md` §8, « Pilote 4, faits ») : plus de
> `glPolygonMode` ; les tronçons du terrain par un pipeline `PolygonMode.LINE` d'ege (`WireframeRenderer`), dans une passe de
> vue d'ege (`ViewPass`) ; sans la capacité `wireframe`, surcouche omise et lignes seules pleines ; aucun changement de gale.
> **Suite pour loader3d (R4.1) et ege (R4.3) : conception dans `doc/RENDER_R4.md`** (2026-12-04, à relire avant tout code ;
> inventaire, graphe de passes minimal d'ege, sous-lots R4.1 et R4.3a à R4.3i, questions Q-R4-1 à Q-R4-5 en §7, tranchées le 2026-12-04 : les recommandations).
> **Suite pour eMapRender (R4.4) et dementia (R4.5) : conception dans `doc/RENDER_R4_GAME.md`** (2026-12-05, à relire avant
> tout code ; inventaire, valeurs de l'appelant au bloc `Draw` (`DrawExtras`), terrain sur le `MeshDrawer` d'ege, frame du jeu
> par `SceneView`, première configuration sous Vulkan (un banc 3D sans ewol), ce que R4.2 et S1 doivent donner, sous-lots R4.4a-b
> et R4.5a-f, questions Q-R4-6 à Q-R4-10 en §8).

Du bas vers le haut, un sous-lot par module :

1. **loader3d** : maillages → `GpuBuffer` + `VertexLayout`, matériaux → `PipelineState` + set 1.
2. **ewol** : chaque couche de compositing écrit dans un **anneau de vertex par frame** au lieu d'un VBO
   réuploadé ; clipping par **scissor** au lieu du viewport ; blend/profondeur dans des `PipelineState`
   préparés (texte, image, SVG, formes). À caler après la refonte d'ewol en cours.
3. **ege** : ombres (cibles profondeur + depth bias), skybox, rendu, post-process sur `RenderPassDesc` ;
   l'ordre des engines devient une liste de passes déclarées (un frame graph minimal : passes, entrées, sorties,
   allocation et redimensionnement des cibles).
4. **eMapRender** : terrain et lumières (set 0 partagé avec ege).
5. **dementia** : `SceneTarget`/`FogRenderer` (MSAA + résolution dans un `RenderPassDesc`), `InsetRenderer`,
   arbres, décalques (`CombatRenderer`), ciel, lab.
6. **eMapFactory*** : le fil de fer passe par `PipelineState` (**fait**, pilote 4 ; le reste de leurs vues est encore
   dessiné par la façade, dans la passe de vue d'ege).

Fin de R4 : suppression de la façade `OpenGL` et des `getRendererId()`. Le test cliquet passe à « zéro appel
GL hors de `gale.render.gl` ».

### R5 : découper en modules Maven (petit)

> **Fait le 2026-12-09** (`RENDER_R5.md`, faits au §6) : gale est le parent de `gale` (API, fenêtres, entrées, ressources, outils de
> shaders, aucun LWJGL), `gale-gl` (le seul à tirer LWJGL et ses natifs), `gale-vk` (FFM) et `gale-null`. Les bibliothèques dépendent
> de `gale` seul, les applications prennent les trois backends en `runtime` ; un backend demandé sans son module est refusé avec le
> nom du module à ajouter. Aucun paquet n'a changé de nom. Vulkan n'a jamais tiré `lwjgl-vulkan`, `lwjgl-vma`, `lwjgl-shaderc` ni
> `lwjgl-spvc` (D6 : FFM, outils de shaders par processus).

`gale` (API, fenêtre, entrées, ressources) · `gale-gl` · `gale-vk` · `gale-null` ; les natives LWJGL
spécifiques (`lwjgl-opengl`, `lwjgl-vulkan`, `lwjgl-vma`, `lwjgl-shaderc`, `lwjgl-spvc`) ne sont tirées que par
le backend qui s'en sert. Mettre à jour l'ordre du `pom.xml` racine et le manifeste.

### R6 : le backend Vulkan (gros)

> **Fait le 2026-12-04 : R6.0 à R6.9** (gale, `f1fc6d9^..ceb01ab`, faits de chaque lot dans `RENDER_VULKAN.md` §9.1 ; mode
> d'emploi dans `RUNTIME.md`, API dans `API.md`). Vulkan tourne en FFM (liaisons générées, allocateur Java, frames sur une timeline,
> programmes et pipelines natifs avec cache disque, passes, copies, blits, mips), dans la fenêtre SDL3 minimale ou hors écran, avec le
> repli automatique sur GL ; vérifié sur lavapipe seulement (jamais un vrai GPU). **R6.10 attend R4 et S1** (images de référence et partie
> complète sous Vulkan). **Ce que R6bis a trouvé prêt (fait le 2026-12-13, ci-dessous)** : la fenêtre par défaut de Vulkan, `sdl`, existe (`WindowBackendProvider.defaultFor`) ;
> les règles de repli sont en place (`RenderBackendProvider.unavailable()` avant la fenêtre : un nom demandé sans repli, le choix par
> défaut annonce le repli une fois) ; il ne restait qu'à monter la priorité de `vulkan` au-dessus de celle de `gl` (50 alors, 100
> pour `gl`) ; `BackendsTest` n'utilise que des fournisseurs factices, donc `mvn test` ne sonde jamais le vrai Vulkan (`vk-fallback-check.sh`
> le fait). **Limite pour R4** : la fenêtre n'est cible d'un `blit` qu'à un échantillon (passe pleine fenêtre, ou `-Dgale.vk.windowSamples=1`).

> **Conception détaillée : `doc/RENDER_VULKAN.md`** (2026-12-03, **validée le 2026-12-04** ; décisions V1-V11 en §11), en lots
> R6.0-R6.10. **Écarts avec la liste ci-dessous** : liaisons FFM générées depuis `vk.xml` au lieu de `lwjgl-vulkan`, allocateur
> Java au lieu de `lwjgl-vma` (D6) ; fenêtre du jeu en SDL3 (D7), minimale dans R6, les entrées en S1, qui passe avant R6bis
> (en parallèle de R4) au lieu de le suivre (§7) ; pas d'`AWTVKCanvas` (LWJGL) : les éditeurs restent en GL ; pas de pool de
> descripteurs par frame (les sets d'anneau ne changent que d'offset) ; les images de référence et la partie complète (R6.10)
> attendent la fin de R4 et S1, et ouvrent R6bis.

- Vulkan 1.3 minimum : *dynamic rendering* (pas de `VkRenderPass`), *synchronization2*. Allocation par
  `lwjgl-vma`. Couches de validation activées en debug.
- Swapchain + surface : GLFW pour le jeu ; pour AWT (les éditeurs), `AWTVKCanvas` de lwjgl3-awt, à valider tôt
  par un prototype (c'est le risque principal côté fenêtre).
- Cache de pipelines haché sur `PipelineState` × `VertexLayout` × programme × formats de cible, persisté sur
  disque.
- Descripteurs : pool par frame pour le set 0, sets mis en cache par matériau.
- Uploads par buffer de staging et anneau transitoire, transitions d'images automatiques dans
  `CommandEncoder.beginPass`.
- Validation : les scènes de référence de R0 en GL et en Vulkan, comparées avec tolérance ; partie complète
  sous Vulkan avec `smoke.sh`.

### R6bis : Vulkan par défaut, OpenGL en compatibilité (demande du 2026-12-02)

> **Fait le 2026-12-13** (décidé le même jour par l'utilisatrice après mesure sur sa machine : Radeon 780M, RADV Mesa 26.3.1, écran
> 165 Hz, **GL ≈ 158 i/s, Vulkan ≈ 150 i/s**, les deux fluides). `VkBackendProvider.PRIORITY` passe à **200** (`gl` reste à 100) : Vulkan est
> le défaut, dans la fenêtre SDL3, et OpenGL le repli automatique, annoncé une fois. Règles ajoutées : (1) **jamais un périphérique logiciel
> par défaut quand OpenGL peut servir** (`RenderBackendProvider.unsuitableByDefault()` ; lavapipe ou llvmpipe seuls : OpenGL, avec une
> ligne `WARN` qui dit pourquoi ; `-Dgale.backend=vulkan` ou `-Dgale.vk.device=cpu` les acceptent, les scripts de contrôle en dépendent) ;
> (2) la fenêtre `awt` imposée ou préférée fait prendre `gl`, `vulkan` + `awt` nommés reste refusé, une fenêtre `sdl` préférée qui échoue
> donne `gl` + `awt` (jamais Vulkan dans AWT) ; (3) les éditeurs (eMapFactory, eMapFactoryZeroK) posent `gale.backend=gl` avant `Gale.run` ;
> les scripts dont les filets sont en GL le posent aussi (`RUNTIME.md`, « Choice and fallback » ; faits dans `RENDER_VULKAN.md` §2 et §9.1).

L'objectif final est un rendu **« full Vulkan »** qui reste compatible avec tout le reste. C'est possible parce
que l'API de §2.1 est **le modèle de Vulkan** (pipelines figés, descripteurs, enregistrement de commandes, frames
en vol, passes explicites) et non un plus petit dénominateur commun : Vulkan s'y branche presque un pour un, et
c'est OpenGL qui l'**émule** (cache d'état, FBO, exécution immédiate). On ne perd donc rien à viser Vulkan.

- **Défaut** : `gale.backend=vulkan` dès que R6 passe les images de référence et une partie complète. OpenGL
  reste le **repli automatique** (pas de Vulkan 1.3, pilote absent, machine virtuelle), annoncé une fois dans le
  journal ; `-Dgale.backend=gl` le force.
- **Paliers de capacités** : `RenderDevice.capabilities()` décrit ce que le backend sait faire (compute,
  *descriptor indexing* / bindless, timestamps, fil de fer…). Une fonctionnalité réservée à Vulkan s'écrit avec
  son chemin de repli GL ou se désactive proprement ; jamais de `if (vulkan)` dans les appelants.
- **SPIR-V format canonique** : les shaders vivent en GLSL 450 compilé en SPIR-V ; le GLSL d'OpenGL n'est plus
  qu'un produit dérivé (SPIRV-Cross).
- **Sans écran** : `smoke.sh` et les images de référence tournent sous Xvfb avec **lavapipe** (Vulkan logiciel de
  Mesa), donc Vulkan se teste aussi sur une machine sans GPU, à côté de llvmpipe pour GL.
- **Fenêtre** : le jeu passe sur GLFW (D1). Les éditeurs (eMapFactory*) peuvent rester en AWT + GL tant que
  `AWTVKCanvas` n'est pas validé ; ils basculent ensuite comme le jeu.
- **Fin de vie d'OpenGL** : le backend GL passe en maintenance (corrections seulement) ; on ne le supprime que si
  plus aucune cible n'en a besoin. Sur Mesa, Zink fait déjà tourner OpenGL au-dessus de Vulkan, ce qui ne demande
  rien de notre côté.

### R7 : d'autres backends (optionnel)

L'API étant à plat, on peut ajouter plus tard un backend : OpenGL ES 3 (Android, Raspberry Pi), Metal via
MoltenVK (macOS, presque gratuit avec Vulkan : extension *portability*), WebGPU. Rien à décider maintenant.

## 4. Décisions

> **Décidé le 2026-12-02 : toutes les recommandations ci-dessous sont retenues.** Jeu en SDL3 (par FFM),
> éditeurs en AWT + GL jusqu'à validation de Vulkan dans AWT ; GL 4.5 minimum ; shaders compilés à la
> construction ; paquets dans gale d'abord, modules Maven en R5 ; ancien moteur d'ege supprimé ; `gale-vk` en
> FFM, `gale-gl` en LWJGL tant qu'il sert. R0 démarre.

| # | Question | Recommandation |
|---|---|---|
| D1 | Fenêtre du jeu : rester sur AWT/Swing ou passer à GLFW ? | **GLFW pour le jeu** (Vulkan et GL natifs, thread de rendu dédié, plus d'EDT) ; **AWT gardé pour les éditeurs** s'ils mêlent des composants Swing. **Remplacée par S5 (2026-12-13) : D1 est levée** — SDL3 à la place de GLFW (S1), aucun éditeur ne mêle de Swing, la fenêtre AWT est supprimée (S5.6, `SDL_S5.md` §1.6). |
| D2 | Version GL minimale ? | **4.5** (`glClipControl`, DSA) ; 4.1 seulement si macOS en GL compte. |
| D3 | Shaders compilés à la construction ou à l'exécution ? | Exécution + cache d'abord, construction quand c'est stable. |
| D4 | Paquets dans gale ou modules Maven tout de suite ? | Paquets d'abord (R2), modules en R5 quand l'API est figée. |
| D5 | Garder l'ancien moteur d'ege (`renderEngine/` …) ? | Le supprimer (R0). |
| D6 | LWJGL gardé ou remplacé par FFM (§6) ? | `gale-vk` en FFM dès le départ, `gale-gl` reste en LWJGL tant qu'il sert. |
| D7 | Fenêtre : SDL3 ou GLFW ? | **SDL3** (manettes, Steam Input, Steam Deck). |

## 5. Risques

- **Volume** : environ 110 fichiers et 90 shaders à toucher. Le parapluie de compatibilité de R2 permet de
  migrer par petits commits sans jamais casser le jeu.
- **Régressions visuelles invisibles aux tests** : d'où les images de référence dès R0, à garder à jour.
- **AWT + Vulkan** : `AWTVKCanvas` est moins éprouvé que `AWTGLCanvas`, d'où un prototype tôt dans R6 (ou
  GLFW partout, voir D1).
- **Coût de chaque changement d'état** en Vulkan (un pipeline par combinaison) : grouper les combinaisons
  dans des `PipelineState` nommés et réutilisés, surtout dans ewol.
- **Chantiers en cours** : la refonte d'ewol touche le compositing et les shaders de thème ; R4.2 passe
  après elle.

## 6. Se passer de LWJGL (question du 2026-12-02)

Deux niveaux, à ne pas confondre :

1. **Aucun `org.lwjgl` dans le code du jeu et des moteurs** : c'est déjà le but de R1 à R5. À la fin, seuls
   `gale-gl` et `gale-vk` (et la fenêtre) le voient ; ewol, ege, eMapRender, dementia ne connaissent que l'API
   gale.
2. **Aucun LWJGL du tout** : possible, puisque le projet compile en Java 25 et que l'API *Foreign Function &
   Memory* (`java.lang.foreign`, finale depuis Java 22) appelle une bibliothèque C sans JNI. C'est la même
   démarche que pour le son (pile Java maison à la place d'OpenAL).

| Ce que LWJGL fournit | Remplacement sans LWJGL | Natif à livrer ? |
|---|---|---|
| Vulkan | liaisons FFM générées par `jextract` sur `vulkan.h` | **non** : `libvulkan` / `vulkan-1.dll` vient du pilote |
| OpenGL | FFM + pointeurs de fonctions obtenus par `GetProcAddress` | non : `libGL` / `opengl32.dll` vient du système |
| Fenêtre, entrées, surface Vulkan, contexte GL (GLFW, lwjgl3-awt) | **SDL3** par FFM (ou GLFW par FFM) | **oui**, une bibliothèque par plateforme |
| VMA (allocation mémoire Vulkan) | petit allocateur Java par blocs | non |
| shaderc (GLSL → SPIR-V) | `glslc` **à la construction** : le jeu ne charge que du SPIR-V | non |
| SPIRV-Cross (SPIR-V → GLSL pour GL, réflexion) | à la construction aussi ; la réflexion est écrite dans un fichier à côté du SPIR-V | non |
| `BufferUtils`, `MemoryUtil`, `MemoryStack` | `Arena`, `MemorySegment` | non |
| Natives empaquetés pour chaque OS/CPU | à faire nous-mêmes, pour SDL3 seulement | — |

Recommandation :

- écrire **`gale-vk` directement en FFM** dès le départ (c'est du code neuf, et Vulkan ne demande aucun natif à
  livrer) ; garder `gale-gl` en LWJGL tant qu'il sert, puis le passer en FFM s'il reste ;
- la fenêtre est le seul vrai coût : **SDL3** plutôt que GLFW, parce qu'elle gère aussi manettes, haptique,
  multi-écran et qu'elle est la base de Steam Input et du Steam Deck (§7) ;
- compiler les shaders à la construction (D3 tranché dans ce sens si LWJGL disparaît).

À terme, `gale` ne dépend plus que de Java, et chaque backend charge seulement la bibliothèque système dont il
a besoin.

**Fait (2026-12-14, S5.8, branche `s5.8-gl-ffm`) :** `gale-gl` appelle OpenGL par les liaisons FFM générées de S5.7
(`render.gl.ffi`), chargées à la création du périphérique par `SDL_GL_GetProcAddress` ; `BufferUtils`, `MemoryStack` et
`MemoryUtil` sont remplacés par la mémoire de travail `GlScratch` et des `Arena` ; `GlContextLoader` et l'état global de LWJGL
sont supprimés ; les poms de gale ne déclarent plus ni LWJGL ni ses natifs, et `RenderApiLwjglRatchetTest` interdit tout
`org.lwjgl` dans les quatre modules (sources, tests, poms, classes compilées). Le natif à livrer se réduit à SDL3
(`SDL_S5.md`, S5.10).

> **Conception de S5 : `doc/SDL_S5.md`** (2026-12-13, décision de l'utilisatrice du même jour, à valider) : la fenêtre AWT
> supprimée, tout dans la fenêtre SDL3 (éditeurs compris), puis `gale-gl` en FFM avec des liaisons générées depuis
> `glcorearb.h` : plus aucun LWJGL. Inventaire de ce qu'AWT donne, parité SDL, sous-lots S5.0-S5.11, Q-S5-1..5.

## 7. Steam

Rien dans l'architecture n'empêche Steam ; quelques points sont à prévoir dès maintenant.

**Intégration Steamworks.** Le SDK expose une API C « à plat » (`steam_api_flat.h`) : appelable par FFM comme
le reste, ou via `steamworks4j` (JNI, éprouvé par des jeux libGDX). On l'enferme dans un module
`dementia-steam` derrière une interface de services de plateforme (succès, statistiques, sauvegardes dans le
nuage, overlay, présence) avec une implémentation **nulle** par défaut : le jeu tourne sans Steam (développement,
tests, itch.io, GOG), comme le son avec `NullSoundSink`. `SteamAPI_RunCallbacks()` est appelé à chaque tour de
la boucle de gale.

**Overlay Steam.** Steam l'injecte dans l'API graphique : une couche Vulkan implicite
(`VK_LAYER_VALVE_steam_overlay`) ou une interception de l'échange de tampons en OpenGL. Conséquences :

- une **vraie fenêtre native** (SDL3 ou GLFW) ; l'overlay est capricieux dans un canvas AWT : encore un argument
  pour sortir le jeu de Swing ;
- gale ne redessine que si `needRedraw` est posé : quand l'overlay est ouvert (rappel `GameOverlayActivated`),
  il faut **forcer le rendu continu** sinon l'overlay reste figé sur les menus d'ewol ; le jeu se met aussi en
  pause ;
- le lanceur Steam ajoute la couche ou le `LD_PRELOAD` par l'environnement : le script de lancement doit les
  transmettre à la JVM sans les écraser.

**Steam Deck et Linux.** Vulkan est le chemin natif (RADV, gamescope), à 1280 × 800. Les manettes passent par
Steam Input, que SDL3 sert directement. Les jeux Linux tournent dans le conteneur *Steam Linux Runtime* : on
livre **une JRE à nous** (`jlink`), jamais celle du système, et les natifs (SDL3, `steam_api`) doivent être
compatibles avec la glibc du runtime.

**Lot proposé** (après R6bis) : **S1** fenêtre SDL3 + rendu continu à la demande ; **S2** module de services de
plateforme + implémentation nulle ; **S3** implémentation Steamworks (overlay, succès, nuage) ; **S4** paquet :
JRE `jlink`, natifs par plateforme, script de lancement, essai sur Steam Deck.

> **Conception de S1 : `doc/SDL_S1.md`** (2026-12-06, à valider ; S1 passe avant R6bis, en parallèle de R4) : les entrées de SDL3
> traduites dans l'API d'entrée de gale sans changer ewol ni dementia, la saisie de texte par `keyboardShow`, la capture relative,
> un contexte GL dans la fenêtre SDL pour jouer dans SDL avant la fin de R4, la bascule du jeu, sous-lots S1.0-S1.7, Q-S1-1..4.
>
> **État de S1 (2026-12-13) : S1.0-S1.7 faits.** L'essai à la main de l'utilisatrice (S1.6) est passé ; **le jeu joue par défaut dans la fenêtre SDL3** (S1.7 : `Gale.setPreferredWindow("sdl")` dans le `main` de dementia, repli sur AWT avec un
> `WARN` si SDL3 ou l'écran manque, `--window=awt|sdl` pour revenir à AWT à la main, `-Dgale.window` toujours prioritaire) ; les éditeurs ne demandent rien et restent en AWT + GL. **S4.7 n'attend plus rien. R6.10 sous `vulkan` + `sdl`
> et R6bis** (Vulkan par défaut : la chaîne `vulkan` + `sdl` → `gl` + `sdl` → `gl` + `awt`, `RUNTIME.md`) sont ce qui reste de la voie Vulkan.

> **Conception de S2 : `doc/PLATFORM_S2.md`** (2026-12-09, à valider) : l'API de services de plateforme dans la base de gale (paquet `platform`, nulle par défaut, `ServiceLoader` et `-Dgale.platform`, pompée à chaque tour, rendu forcé et pause sous l'overlay) et Steam dans un module `gale-steam` plutôt que `dementia-steam` (Q-S2-1), sous-lots S2.0-S2.4, Q-S2-1..6.

> **Conception de S4 : `dementia/doc/PACKAGING_S4.md`** (2026-12-10, à valider) : JRE `jlink` depuis un JDK portable épinglé (celle d'Arch exige la glibc 2.38), natifs par chemin explicite (SDL3 livrée, jamais le chargeur Vulkan), lanceur qui garde l'environnement de l'overlay, conteneur *sniper*, `display.json` hors du nuage, sous-lots S4.0-S4.10, Q-S4-1..8.

> **Conception de S5 : `doc/SDL_S5.md`** (2026-12-13, à valider) : tout passe dans la fenêtre SDL3 (éditeurs, outils, exemples),
> la fenêtre AWT, `lwjgl3-awt` et `lwjgl-jawt` sont supprimés, puis OpenGL est appelé par FFM : gale ne dépend plus que de Java et
> de SDL3. Après S5, la chaîne de R6bis finit en `vulkan` + `sdl` → `gl` + `sdl` → échec nommé. **S5.6 (la fenêtre AWT supprimée) est faite** : `-Dgale.window=awt` est refusé, la chaîne finit ainsi.

> **Windows (lot S4W de dementia : `dementia/doc/PACKAGING_S4W.md`, 2026-12-15 : S4W.0 à S4W.6 faits)** : le paquet Windows x86-64 se construit depuis Linux (JRE `jlink` sur les `jmods` Windows de Temurin, `SDL3.dll` officielle, lanceur de `jpackage` pris dans le `jmod`) et n'embarque ni `vulkan-1.dll` ni `opengl32.dll` (ceux du pilote). Sans `--backend`, le choix est le même que sous Linux : Vulkan, puis OpenGL quand `vulkan-1.dll` manque, quand le pilote n'a pas de périphérique Vulkan 1.3 ou quand il est logiciel ; `-Dgale.backend=vulkan` n'est jamais remplacé (`Backends.chooseByPriority`, `VulkanLoader.open`). La fenêtre SDL redimensionnée est recentrée puis tenue dans les bornes utilisables de son écran (`SdlWindow.fitOnDisplay`). **Steam sous Windows** (un dépôt Windows dans la même application, `steam_api64.dll`, structures de rappel sur 8 octets, Auto-Cloud entre Linux et Windows) est le lot S4W.9, après S3, S4.10 et un essai sur un vrai PC Windows (S4W.7) : `dementia/doc/PACKAGING_S4W.md` §6.2 et §7.1.
