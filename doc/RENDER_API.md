# Lot R2 : l'API de rendu neutre et son backend OpenGL

Date : 2026-12-02. Document de conception, à relire **avant tout code**. Il prolonge `RENDER_BACKENDS.md` (le plan,
décisions en §4) : ce qui y est décidé n'est pas rediscuté. Les chemins `module/…:ligne` renvoient au code qui fonde
un choix.

> **Historique (2026-12-08, R4.6h)** : la façade `OpenGL`, `GlInterop`, `FacadeMode`, la restitution de l'état (`handBack`,
> `restoreForFacade`) et les ressources héritées dont ce document parle au présent (§4 en entier, les faits de R2.4 à R2.10 et des
> pilotes de R4) sont **supprimés** (`RENDER_R4_EDITORS.md` §7, « R4.6h »). L'API, ses backends et la chaîne de shaders sont inchangés.
> Le suivi d'état de GL (`GlState`, les énumérations `GlFlag`...) est devenu privé à `render.gl` ; chaque `GlDevice` a son `GlStateCache`.

## 0. En bref

- L'API (`org.atriasoft.gale.render`) est **le modèle de Vulkan en Java** : pipelines immuables, sets de ressources
  + push constants, commandes enregistrées, passes explicites (rendu dynamique), frames en vol. GL l'émule. Aucun type
  LWJGL n'y figure ; toute donnée entre en `MemorySegment` (un tableau ou un `Buffer` NIO s'y enveloppe sans copie).
- Quatre fréquences de données : **set 0 vue** (par passe), **set 1 matériau**, **set 2 bloc par dessin** (anneau de
  la frame, offset dynamique) et **push constants** (≤ 128 o). Le set 2 précise la décision « set 0 / set 1 / push » :
  les 8 lumières choisies par entité ou par chunk font 640 o, cinq fois trop pour des push constants.
- La façade `OpenGL` **n'est pas réécrite par-dessus l'API** : elle reste à côté, amincie, `@Deprecated`, et partage
  avec le backend GL **un seul suivi d'état**. Les deux s'entrelacent dans la même frame ; Vulkan refuse la façade.
- Les shaders actuels restent valides. Sur GL, un programme « hérité » est compilé depuis son source GLSL 400 comme
  aujourd'hui. Prototype : **37 des 52 programmes** compilent tels quels en SPIR-V Vulkan valide
  (`glslangValidator -V -R`, uniforms libres rangés dans un bloc) ; les 15 échecs sont tous dans ewol.
- La profondeur [0, 1] se bascule **par dessin** (`glClipControl` fait partie de l'état appliqué : [0, 1] pour un
  dessin de l'API, [-1, 1] pour un dessin de la façade) et non par un commit global : la profondeur fenêtre est la
  même dans les deux conventions (§7).
- R2 est fini quand les 5 scènes de référence sont à 0 px avec toutes les ressources gale bâties sur l'API, le ciel
  de dementia dessiné par l'encodeur, et une grille de fonctionnalités identique au pixel par la façade et par l'API.

## 1. Objectifs, non-objectifs, définition de « fini »

**Objectifs.**

- L'API complète pour ce que les appelants font aujourd'hui (inventaire du plan §1), avec trois implémentations :
  GL (`render.gl`), null (`render.nil`), et le contrat que Vulkan (`gale-vk`, R6) remplira presque un pour un.
- Les ressources de gale (`ResourceTexture2`, `ResourceVirtualArrayObject`, `ResourceProgram`, `VertexArray`…)
  deviennent des enveloppes sur les objets de l'API.
- La frame devient explicite (`Frame`), avec frames en vol et destruction différée branchée sur `ResourceManager`.
- La fenêtre se sépare du rendu (`WindowBackend`, `RenderBackendProvider`, `ServiceLoader`).
- La chaîne de shaders natifs (début de R3, avancé ici) et **un premier appelant réel** : le ciel de dementia.

**Non-objectifs.** Vulkan (R6), SDL3 (S1), modules Maven (R5), migration d'ewol, ege, eMapRender, loader3d (R4),
portage des ~100 fichiers de shaders (avec leurs appelants, R3/R4), instancing, compute, SSBO, requêtes GPU, Z inversé.
La performance doit rester celle d'aujourd'hui (on gagne seulement le `glGetError` retiré du chemin chaud).

**Fini quand :**

1. `dementia/tools/reference-images.sh compare` passe les 5 scènes **à 0 px** : tous les objets GPU des ressources
   gale sont créés par `RenderDevice`, la frame est pilotée par `Frame`, `SkyRenderer` dessine par l'encodeur ;
2. `gale/tools/render-api-check.sh` (nouveau, Xvfb comme les images de référence) dessine une grille de cas par la
   façade puis par l'API, **0 px d'écart** : MSAA + résolution couleur et profondeur, passe profondeur seule +
   échantillonnage comparé, blend constant, polygon offset, fil de fer, scissor, effacement d'un rectangle en cours de
   passe, cube map, anneau transitoire, relecture ;
3. un test sans écran (backend null + fenêtre headless) fait tourner une application gale dans `mvn test` ;
4. la façade marche encore partout, les cliquets passent (imports LWJGL hors gale = 0, appels de façade ≤ aujourd'hui).

## 2. L'API

Conventions du dépôt : interfaces, records, énumérations ; paramètres `final` ; un commentaire d'une ligne par
élément. Les extraits montrent les signatures, pas le code.

### 2.1 Le périphérique et ses capacités

```java
/** Entry point of a backend: makes the objects and runs the frames. Render thread only, unless said otherwise. */
public interface RenderDevice extends AutoCloseable {
	/** Limits, optional features and formats of the backend. Any thread. */
	DeviceCapabilities capabilities();
	/** A buffer; STATIC takes its whole content here, DYNAMIC may start empty (initialData null). */
	GpuBuffer createBuffer(final BufferDesc desc, final MemorySegment initialData);
	/** A texture, empty (render target) or filled later by upload(). */
	GpuTexture createTexture(final TextureDesc desc);
	/** A sampler, cached by its description: shared, never destroyed by the caller. */
	Sampler sampler(final SamplerDesc desc);
	/** A program from its two stages: build outputs (native), or GLSL source on GL (legacy, §5.4). */
	ShaderProgram loadProgram(final Uri vertex, final Uri fragment);
	/** An immutable pipeline, cached by its description (record equality; the label is not part of it). */
	Pipeline pipeline(final PipelineState state, final String label);
	/** The resources of one set of a program layout (textures + samplers, static blocks, ring blocks). */
	ResourceSet createResourceSet(final SetLayout layout, final List<ResourceBinding> bindings);
	/** Replace part of a DYNAMIC buffer, at most once per frame (rule of §2.2: Vulkan applies it to the whole frame). */
	void upload(final GpuBuffer target, final long offset, final MemorySegment data);
	/** Replace a region of a texture: rows tightly packed, row 0 first, in the texture's format. */
	void upload(final GpuTexture target, final TextureRegion region, final MemorySegment pixels);
	/** Start a frame: waits for its slot, recycles its ring, destroys what is retired. */
	Frame beginFrame();
	/** Destroy an object once no frame in flight can use it. Any thread. */
	void destroyLater(final GpuObject object);
}

/** What a backend can do; a caller branches on these, never on the backend's name. */
public record DeviceCapabilities(String backend, String apiVersion, String deviceName, int framesInFlight,
		int maxTextureSize, int maxSamples, int maxPushConstantBytes, int maxUniformBlockBytes,
		int uniformOffsetAlignment, int maxSamplersPerStage, boolean wireframe, boolean wideLines, boolean depthBiasClamp,
		float maxAnisotropy, Set<TextureFormat> colorTargetFormats, Set<TextureFormat> depthFormats, Set<DepthResolve> depthResolves,
		Set<Integer> sampleCounts, Set<TextureFormat> blendableFormats, Set<TextureFormat> blitSourceFormats,
		Set<TextureFormat> blitTargetFormats, Set<TextureFormat> linearFilterFormats) {}
```

**Nombres d'échantillons.** `sampleCounts` est l'ensemble des nombres que le périphérique accepte pour une cible, couleur et profondeur
ensemble : toujours 1, puis des puissances de deux, **avec des trous possibles** (Vulkan ne garantit que 1 et 4 ; lavapipe a 1, 4 et 8,
pas 2) ; `maxSamples` en est le plus grand. GL déclare toutes les puissances de deux jusqu'à `GL_MAX_SAMPLES`, le périphérique nul jusqu'à 8.
`RenderRules.checkTexture` refuse un autre nombre par une `RenderException` qui donne l'ensemble et la réponse de l'assistant
`caps.closestSupportedSamples(n)` : le plus grand nombre accepté qui ne dépasse pas `n` (1 en dessous de 1 ; on arrondit vers le bas : une
fenêtre à 2 échantillons sur un périphérique qui a 1 et 4 donne 1, jamais 4). `caps.supportsSamples(n)` répond par oui ou non. Un appelant
qui tire son nombre d'une fenêtre ou d'un réglage passe par `closestSupportedSamples` avant de faire sa cible. Le constructeur à dix-sept
composantes (sans `sampleCounts`) reste : il prend toutes les puissances de deux jusqu'à `maxSamples`.

**Blend et cibles** (R6.4, relecture). `blendableFormats` (sous-ensemble de `colorTargetFormats`, `caps.supportsBlend(format)`) liste les cibles
couleur où un pipeline peut mélanger : GL et le périphérique nul, toutes (il n'y a pas de format entier) ; Vulkan, celles dont les
caractéristiques ont `COLOR_ATTACHMENT_BLEND`. `RenderRules.checkBlendTarget` refuse (`RenderException`) un `BlendState` activé dans une passe
dont un attachement couleur n'y est pas, à `PassRules.setPipeline` ; sans mélange, tout format va. Les constructeurs à dix-sept et dix-huit
composantes restent : blendables = cibles couleur. **Signe des entrées** : `RenderRules.checkPipeline` compare aussi le signe d'un attribut
entier à l'entrée du shader (`INT`, `INT2`..`INT4` ↔ `int`, `ivecN` ; `UINT` ↔ `uint`).

**Copies, blits et chaînes de mips** (R6.6). `blitSourceFormats` et `blitTargetFormats` listent les formats qu'un `blit` lit et écrit,
`linearFilterFormats` ceux qu'il lit en `Filter.LINEAR` : GL et le périphérique nul, tous les formats pour les deux premiers et les formats
couleur pour le troisième (la profondeur se copie en `NEAREST`) ; Vulkan, `FORMAT_FEATURE_BLIT_SRC`, `BLIT_DST` et `SAMPLED_IMAGE_FILTER_LINEAR`.
`caps.supportsBlit(de, vers, filtre)` et `caps.supportsMipmaps(format)` répondent (une chaîne est une suite de blits `LINEAR` d'un format sur
lui-même : jamais une profondeur). `FrameRules` refuse, par une `IllegalArgumentException` qui nomme le format et le backend, un `blit` dont
la source ou la cible n'est pas blittable ou dont la lecture `LINEAR` ne se filtre pas, et un `generateMipmaps` de format sans chaîne. Les
constructeurs à dix-sept, dix-huit et dix-neuf composantes restent : blit de tous les formats, filtre linéaire des formats couleur.
Les règles communes ajoutées par R6.6, pour que GL n'accepte rien que Vulkan ne sache faire : (1) **la fenêtre n'est jamais la source**
d'une copie ou d'un blit (en mémoire elle est à l'envers sous Vulkan, et source seulement sans multi-échantillonnage ; `captureWindow` ou
`readback` la lisent) **et n'est la cible que d'un `blit`**, pas d'une `copyTexture` : le chemin « rendre à une échelle plus basse, puis
blitter dans la fenêtre ». Ses lignes y suivent la convention de l'API (rectangle compté depuis le bas, la ligne du bas de la source sur
la ligne du bas du rectangle) : GL blitte dans le framebuffer 0, Vulkan dans `VkWindow.colorTexture()` (l'image de la fenêtre, d'où part la
swapchain) avec les coins en Y échangés ; `captureWindow` relit la même chose sur les deux (`TransferScenarios.blitIntoTheWindow`, égal à
l'octet à un modèle, en `NEAREST`). **La fenêtre doit avoir un seul échantillon** (Vulkan ne blitte pas dans une image multi-échantillon,
GL n'y blitte qu'à la même taille) : avec les 4 échantillons par défaut le blit est refusé, `IllegalArgumentException` qui dit le nombre
d'échantillons ; il faut alors une passe qui dessine un rectangle plein dans la fenêtre, ou une fenêtre sans multi-échantillonnage
(`-Dgale.vk.windowSamples=1` pour Vulkan, test) ; (2) **deux rectangles d'une même texture, même niveau, même couche, qui se recouvrent** sont refusés (Vulkan ne définit
pas cette copie ; sans recouvrement elle est permise, la sous-ressource passe en `GENERAL` le temps de la copie ; **un blit `LINEAR` dans une même
sous-ressource est refusé** même rectangles à l'écart, le filtre lisant au-delà du bord de la source, là où deux rectangles qui se touchent
écrivent : utiliser `NEAREST` ou une autre texture) ; (3) **`UploadTracker` suit les
copies** : un `upload` qui suit, dans la même frame, une copie, un blit ou une chaîne qui a lu ou écrit ces octets (la plage de la copie, pas
le buffer entier) ou ces texels (le rectangle, le niveau et la couche) **prend effet à sa place dans l'ordre des appels**, comme sous GL
qui l'exécute à l'appel : Vulkan joue d'ordinaire les envois avant toutes les commandes de la frame, il enregistre celui-ci dans le tampon
des passes, entre les commandes déjà enregistrées et les suivantes (`UploadTracker.onUpload` rend vrai, `VkFrame.recordUpload` : le
staging est déjà rempli, une copie entre deux barrières de `BarrierPlanner`). Un atlas de glyphes peut donc envoyer un glyphe, faire la
chaîne de mips, envoyer le suivant et refaire la chaîne dans une frame. **Il faut qu'aucune passe ne soit ouverte** (rien ne se copie dans
une passe) : sinon `IllegalStateException`, sur tous les backends, et le refus n'enregistre rien (fermer la passe, réessayer). Un envoi
sans rapport avec une copie de la frame (octets ou texels qu'elle n'a pas touchés) reste, sous Vulkan, joué avant les passes. **Reste
refusé** : un envoi sur une texture déjà échantillonnée par un dessin de la frame et sur un buffer déjà dessiné (règle de §2.2, qui
tient pour une autre raison : un envoi enregistré après un dessin ne le ferait voir qu'au dessin suivant sous GL, et une frame déjà
dessinée n'a pas de « place » où le mettre dans une passe ouverte), un second envoi sur les mêmes octets ou texels ; (4) **un blit est correct en couleur,
partout** : une source `RGBA8_SRGB` est décodée en lumière linéaire, une cible `RGBA8_SRGB` encodée, l'alpha jamais (ce que fait
`vkCmdBlitImage`) ; sous GL le blit se fait avec `GL_FRAMEBUFFER_SRGB` allumé le temps de l'appel (`GlFrame`, par le cache d'état : remis
à sa valeur ensuite, l'état de la façade ne bouge pas), sans quoi `glBlitNamedFramebuffer` recopie les octets. Donc sRGB vers UNORM décode,
UNORM vers sRGB encode, sRGB vers sRGB à la même taille rend les mêmes octets, et un blit `LINEAR` 2 pour 1 d'un damier sRGB moyenne en lumière
linéaire (187 ou 188 pour 0 et 255, non les 127 des octets) ; une chaîne de mips d'une texture sRGB fait de même (`glGenerateMipmap` aussi).
Vérifié par `TransferScenarios.srgbBlits` et `srgbMips`, les mêmes sous GL (llvmpipe) et sous Vulkan (lavapipe), contre un modèle en Java
(`MipReference.levelsSrgb`, décodage, moyenne, encodage) : écart mesuré au modèle 0,70 (sRGB vers UNORM : un octet décodé est arrondi), 0,52
(UNORM vers sRGB, LINEAR en lumière linéaire, chaque niveau de chaîne), 0,00 (aller et retour) ; tolérance 0 là où le modèle donne un entier,
un octet sinon ; GL et Vulkan donnent les mêmes octets. Non mesuré sur un GPU réel (Mesa seulement) : la règle de la spécification (§18.3.1,
décodage de la lecture sRGB, encodage de l'écriture si `FRAMEBUFFER_SRGB`) est celle que suivent les pilotes. Les
copies, blits et chaînes se font **dans une frame, hors passe** (`requireNoPass`), sur le fil de rendu ; les groupes de débogage aussi (dans
Vulkan, `vkCmdBeginDebugUtilsLabelEXT` : les messages de validation les citent, `VkDebugMessenger` les ajoute en fin de message). Les noms
des objets (`label` des descriptions) vont à `vkSetDebugUtilsObjectNameEXT` sous `-Dgale.debug=true`, ainsi que ceux des tampons de commandes des
frames (`gale frame slot N passes|uploads`).

**Fermer et abandonner.** Contrat commun : après `close()` ou `abandon()` (le premier des deux), de n'importe quel fil, tout appel est
refusé (`IllegalStateException`, `destroyLater` sans effet, `deferDestruction` retourne `false`) et les objets sont marqués détruits.
GL et le périphérique nul : `abandon()` n'appelle jamais l'API (le contexte est perdu, un nouveau peut être courant : les noms GL
désigneraient d'autres objets), `close()` hors du fil de rendu fait de même. **Vulkan** (choix de R6.2, revue) : aucun contexte ne
se perd, les `VkDevice`, mémoire et objets restent valides quel que soit le fil ; ce qui est interdit, c'est de toucher depuis un autre
fil à ce que le fil de rendu possède (la file, les envois en attente `VkUploads`, l'allocateur) ou de détruire sous une frame en cours.
D'où : `abandon()` et `close()` posent `closed` et marquent les objets détruits (de simples drapeaux) de n'importe quel fil, puis la
**destruction réelle** (`vkDeviceWaitIdle`, objets, échantillonneurs, pool d'envois, mémoire, périphérique, et l'instance si
demandée) se fait **sur le fil de rendu seulement** : tout de suite quand l'appel y est fait (`abandon()` détruit alors, à la différence
de GL : le nom de la règle « aucun appel » ne vaut que pour un contexte), sinon au prochain `close()` sur le fil de rendu, ou à défaut au
prochain appel du périphérique sur ce fil (qui lève alors l'`IllegalStateException`). L'appelant hors du fil de rendu doit donc ce
`close()` : une instance ne se ferme qu'après (`VulkanInstance.close()` nomme les périphériques ouverts). **`GaleContext` le doit
(R6.3)** : il garde les périphériques qu'une perte de contexte abandonne (`operatingSystemOpenGlContextDestroy`, peut-être d'un autre
fil) et les ferme sur le fil de rendu, au périphérique suivant (`setRenderDevice`) ou à la fin de l'application ; sur GL et le nul, ce
`close()` après un abandon ne fait rien. Les `deferDestruction` en
attente sont exécutées par un `close()`, oubliées par un `abandon()` (comme GL). Aucun appel Vulkan hors du fil de rendu, `VkUploads` n'est lu que par la destruction.

### 2.2 Buffers et modèle d'upload

```java
/** Every object of a device: a label for the debug tools, destroyed through destroyLater only. */
public interface GpuObject { String label(); boolean isDestroyed(); }
/** Opaque buffer; no GL name, no VkBuffer in sight. */
public interface GpuBuffer extends GpuObject { BufferDesc desc(); }
public record BufferDesc(String label, long size, Set<BufferUsage> usage, BufferUpdate update) {}
public enum BufferUsage { VERTEX, INDEX, UNIFORM, TRANSFER_SRC, TRANSFER_DST }
/** STATIC: content given at creation, never changed. DYNAMIC: replaced by upload(), at most once per frame. */
public enum BufferUpdate { STATIC, DYNAMIC }
/** A piece of the frame's ring: write it through memory, use it in this frame only. */
public record TransientSlice(GpuBuffer buffer, long offset, long size, MemorySegment memory, long frame) {}
```

| Données | Exemples | Chemin | GL | Vulkan |
|---|---|---|---|---|
| immuables | maillages loader3d, chunks de terrain, impostors (`TreeRenderer.java:455-457`) | `STATIC` à la création | `glNamedBufferStorage(data, 0)` | staging + copie dans le flux d'upload |
| changées parfois | maillage dynamique, édition de terrain | `DYNAMIC` + `upload` | `glNamedBufferSubData` | staging + copie + barrière, avant les passes de la frame |
| refaites à chaque frame ou dessin | couches d'ewol (`CompositingDrawing.java:370-376`), `LitMeshRenderer.java:343-348`, effets de combat, `ResourceColored3DObject`, blocs du set 0 et du set 2 | anneau : `frame.transientVertices/Indices/Uniforms` | un buffer persistant mappé, une région par frame en vol, `glFenceSync` | buffer host-visible cohérent, une région par frame en vol |

**Règle d'upload, la même partout.** Vulkan copie avant les passes de la frame : un `upload` est vu par toute la
frame, y compris par les dessins enregistrés avant lui. GL, lui, le voit à partir du dessin suivant. D'où la règle :
un buffer `DYNAMIC` change **au plus une fois par frame, octet par octet** (deux `upload` à des plages qui ne se recouvrent pas sont
permis, un recouvrement est refusé), et jamais entre deux dessins qui doivent voir deux contenus ;
ce qui change entre deux dessins passe par l'anneau. Le backend GL vérifie la règle en mode debug (un `upload` sur un
buffer déjà dessiné dans la frame lève une erreur), pour que GL échoue là où Vulkan dessinerait faux.

La règle vaut pour **tout buffer `DYNAMIC` lu par un dessin** : un buffer de sommets ou d'index, mais aussi un
`UNIFORM` lié par `ResourceBinding.Block` à un set que le dessin utilise (le dessin « lit » ce qu'il y a dans les
sets du pipeline). Elle vaut aussi pour les **textures**, texel par texel : une région (niveau, couche, rectangle) ne
reçoit **qu'un upload par frame** (deux régions disjointes, comme les six faces d'un cube ou deux glyphes d'un atlas, sont
permises ; un recouvrement est refusé), et **plus aucun upload dès qu'un dessin de la frame a échantillonné la
texture** (Vulkan enregistre les uploads de texture avant les passes de la frame, comme ceux des buffers). Conséquence
pour l'atlas de glyphes d'ewol : ses ajouts et son agrandissement se font **avant** les dessins de la frame (mise en
page, puis uploads, puis passe) ; un glyphe nouveau découvert pendant le dessin attend la frame suivante ou force la mise
en page à passer avant. Les uploads faits entre deux frames comptent pour la suivante.

**Types d'entrée.** Un seul : `MemorySegment`. `MemorySegment.ofArray(float[])`, `MemorySegment.ofBuffer(floatBuffer)`
(tas ou direct) et les segments d'une `Arena` s'y ramènent sans copie. Le backend GL (LWJGL) passe l'adresse d'un
segment natif (`nglNamedBufferSubData`) ou le tableau d'un segment de tas ; le backend Vulkan (FFM) copie dans son
staging. `OpenGL.createFloatBuffer` disparaît avec la façade.

### 2.3 Textures et samplers

```java
public interface GpuTexture extends GpuObject { TextureDesc desc(); }
/** mipLevels 0 = the whole chain, made by CommandEncoder.generateMipmaps. samples > 1 = multisample target. */
public record TextureDesc(String label, TextureKind kind, TextureFormat format, int width, int height, int layers,
		int mipLevels, int samples, Set<TextureUsage> usage) {}
public enum TextureKind { TEXTURE_2D, TEXTURE_2D_ARRAY, CUBE }
public enum TextureUsage { SAMPLED, COLOR_TARGET, DEPTH_TARGET, TRANSFER_SRC, TRANSFER_DST }
/** No RGB8: an RGB image is widened to RGBA8 on upload (Vulkan rarely samples RGB8). */
public enum TextureFormat { RGBA8, RGBA8_SRGB, BGRA8, R8, RG8, RGBA16F, R32F, DEPTH16, DEPTH24, DEPTH32F, DEPTH24_STENCIL8 }
/** Same simple name as backend3d.TextureFormat: the facade keeps the old one, converted, until it is removed. */
public record TextureRegion(int x, int y, int width, int height, int mipLevel, int layer) {}
public interface Sampler { SamplerDesc desc(); }
/** compare null = plain sampling; set = hardware comparison (sampler2DShadow). */
public record SamplerDesc(Filter minFilter, Filter magFilter, MipFilter mipFilter, Wrap wrapU, Wrap wrapV, Wrap wrapW,
		BorderColor border, CompareFunc compare, float maxAnisotropy) {
	// LINEAR_CLAMP, NEAREST_CLAMP, LINEAR_REPEAT, LINEAR_MIPMAP_REPEAT, SHADOW (linear, border white, LESS_OR_EQUAL)
}
```

Le sampler est séparé de la texture. C'est ce qui manque aujourd'hui à `EngineShadow.java:255-269`, qui coupe la
comparaison de la carte d'ombre pour l'afficher puis la remet : on aura deux samplers (`SHADOW` et `NEAREST_CLAMP`)
sur la même texture. `SHADOW` reprend `ShadowMapResources.java:86-99` (bord blanc, comparaison matérielle).

### 2.4 Disposition des sommets

```java
/** Vertex input of a pipeline: buffers (bindings) and attributes (locations). */
public record VertexLayout(List<VertexBinding> bindings, List<VertexAttribute> attributes) {
	/** The four separate streams of ResourceVirtualArrayObject: 0 position, 1 uv, 2 normal, 3 colour. */
	public static final VertexLayout SEPARATE_STREAMS = ...;
}
public record VertexBinding(int binding, int stride, boolean perInstance) {}
/** INT and UINT formats are read as integers (ivec/uint in the shader), as VertexArray does since 3c96bf0. */
public record VertexAttribute(int location, int binding, VertexFormat format, int offset) {}
public enum VertexFormat { FLOAT, FLOAT2, FLOAT3, FLOAT4, UNORM8X4, INT, INT2, INT3, INT4, UINT }
public enum IndexType { UINT16, UINT32 }
```

Les emplacements 0-3 gardent leur sens actuel (`ResourceProgram.java:944-948`). La liaison par nom avant l'édition de
liens disparaît : un shader natif déclare ses `layout(location)`. `drawElements8` (index 8 bits) est converti en 16 bits
au chargement. QUAD, QUAD_STRIP et LINE_LOOP n'existent pas en Vulkan : l'API les refuse. loader3d les déclare sans
les dessiner (`ResourceMesh.java:524-525` journalise un TODO, `ResourceStaticMesh.java:9` part de QUAD_STRIP) ; sa
migration (R4.1) les convertit en triangles et en lignes au chargement.

### 2.5 Programmes, réflexion, uniforms par nom

```java
/** Two stages linked, with what the build-time reflection says about them. */
public interface ShaderProgram extends GpuObject {
	ProgramReflection reflection();
	/** Where a uniform lives, by its GLSL name ("in_lights[3].color"); ABSENT if the program has none. */
	UniformRef uniform(final String name);
}
public record ProgramReflection(ShaderDialect dialect, List<VertexInput> inputs, List<SetLayout> sets,
		BlockLayout pushConstants) {}
/** NATIVE: GLSL 450 with sets (build outputs). LEGACY: GLSL 400 loose uniforms, GL only (§5.4). */
public enum ShaderDialect { NATIVE, LEGACY }
public record VertexInput(String name, int location, UniformType type) {}
public record SetLayout(int set, List<BindingLayout> bindings) {}
/** One binding of a set; glSlot is the texture unit or uniform-buffer point the GL backend uses (§2.7). */
public record BindingLayout(int binding, BindingKind kind, String name, int count, BlockLayout block,
		TextureKind dimension, boolean shadow, int glSlot) {}
/** RING_BLOCK: filled per bind from the frame ring (dynamic offset); BUFFER_BLOCK: a UNIFORM GpuBuffer. */
public enum BindingKind { RING_BLOCK, BUFFER_BLOCK, TEXTURE }
/** std140 layout of a block, nested for structs and arrays of structs. */
public record BlockLayout(String name, int size, List<BlockMember> members) {}
public record BlockMember(String name, UniformType type, int offset, int arrayLength, int arrayStride,
		BlockLayout struct) {}
/** set -1 = push constants. ABSENT: every write to it is ignored, as getUniform() == -1 is today. The strides come from the
 *  layout of the block (reflection, or BlockLayout.builder in STD140 or STD430), not from the type. */
public record UniformRef(int set, int binding, int offset, UniformType type, int arrayLength, int arrayStride,
		int matrixStride) {}
/** CPU copy of one block or of the push constants, written by UniformRef with its strides (matrices column-major). */
public final class UniformData { /* set(ref, float...), set(ref, int...), set(ref, Vector3f), set(ref, Color),
	set(ref, Matrix4f), MemorySegment data(), long version() */ }
```

**Uniforms par nom.** `program.uniform("in_lights[3].color")` se résout une fois (comme `getUniform` aujourd'hui,
`ResourceProgram.java:282`) en `(set, binding, offset, type)`. Un shader natif garde les noms actuels comme membres de
ses blocs (`in_matrixProjection` devient un membre du bloc `View`) : le code Java des appelants change peu. Le build
vérifie qu'un nom n'existe qu'une fois par programme. Une `UniformRef` écrite dans le `UniformData` d'un autre bloc
lève `IllegalArgumentException`. `Matrix4f` d'etk est en lignes : `set(ref, Matrix4f)` l'écrit en colonnes, comme le
`transpose = true` d'aujourd'hui.

**« Un programme garde ses uniforms ».** `ComponentRenderTerrain.java:165-181` envoie les uniforms partagés une seule
fois par balayage et compte sur leur persistance. Avec l'API, c'est `UniformData.version()` : un bloc lié deux fois
sans changement dans la frame réutilise la même tranche de l'anneau. Le même code marche en GL et en Vulkan.

**Les valeurs sont lues au dessin, pas à la liaison.** `bindSet(set, resources, data)`, `setDrawUniforms(data)` et
`pushConstants(data)` retiennent le `UniformData` lui-même ; à chaque dessin, le backend copie vers l'anneau (via
`RingBlockCache`, clé (donnée, `version()`)) les blocs des sets que le pipeline courant utilise, et envoie les push
constants si leur version a changé depuis le dernier envoi (ou si le pipeline a changé). Lier une fois, changer les
lumières par chunk, dessiner : chaque dessin voit les valeurs du moment (motif de `ComponentRenderTerrain`). Un bloc
inchangé coûte une comparaison de version, pas une copie. **`setDrawUniforms` ne sert que le set 2 qui porte son bloc Draw seul** :
un set 2 qui porte autre chose (une texture) veut un `ResourceSet` et `bindSet(2, set, data)`. `PassRules` le refuse pareil sur
tous les backends (`IllegalArgumentException` à `setDrawUniforms` si le pipeline est connu, au dessin sinon, « holds more than its
Draw block »), la garde de Vulkan (`VkDescriptors.drawSet`) n'est plus qu'un filet. `UniformData.data()` est en lecture seule : toute écriture passe
par `set(...)`, qui tient `version()` à jour. Les foulées d'un tableau et d'une colonne de matrice viennent de la
disposition du bloc : std140 pour les blocs des sets, **std430 pour des push constants** écrites comme un bloc
`push_constant` de GLSL Vulkan (`float w[4]` : foulée 4 en std430, 16 en std140) ; la réflexion les donne, et
`BlockLayout.builder(nom, Packing.STD430)` les calcule pour une disposition faite à la main.

Fichier de réflexion (`terrain.frag.refl.json`, produit au build, lu par jackson) :

```json
{ "stage": "fragment", "dialect": "native", "source": "emaprender/data/terrain.frag", "sourceHash": "sha256:…",
  "inputs":  [ { "name": "io_color", "location": 0, "type": "vec4" } ],
  "sets": [ { "set": 0, "bindings": [
      { "binding": 0, "kind": "ring", "name": "View", "glSlot": 0, "block": { "size": 1104, "members": [
          { "name": "in_lightSpaceMatrix", "type": "mat4", "offset": 256, "arrayLength": 12, "arrayStride": 64 } ] } },
      { "binding": 1, "kind": "texture", "name": "in_shadowMap", "count": 12, "dim": "2D", "shadow": true, "glSlot": 0 } ] },
    { "set": 2, "bindings": [ { "binding": 0, "kind": "ring", "name": "Draw", "glSlot": 16, "block": { "…": "…" } } ] } ],
  "pushConstants": { "size": 64, "members": [ { "name": "in_matrixTransformation", "type": "mat4", "offset": 0 } ] } }
```

### 2.6 L'état de pipeline et sa clé

```java
/** Everything fixed at pipeline creation. A record: equals/hashCode are the cache key. */
public record PipelineState(ShaderProgram program, VertexLayout vertexLayout, Topology topology, RasterState raster,
		DepthState depth, BlendState blend) {}
public record RasterState(CullMode cull, FrontFace frontFace, PolygonMode polygonMode, DepthBias depthBias,
		float lineWidth) {}
public record DepthBias(float constant, float slope, float clamp) { /* NONE */ }
public record DepthState(boolean test, boolean write, CompareFunc func) { /* OFF, LESS_WRITE, LEQUAL_READ */ }
/** One attachment's blend; the constant colour is dynamic (setBlendConstant). */
public record BlendState(boolean enabled, BlendFactor srcColor, BlendFactor dstColor, BlendOp colorOp,
		BlendFactor srcAlpha, BlendFactor dstAlpha, BlendOp alphaOp, ColorMask writeMask) {
	// OPAQUE, ALPHA (= blendFuncAuto, alpha channel included), ADDITIVE, CONSTANT_ALPHA
}
public enum Topology { POINTS, LINES, LINE_STRIP, TRIANGLES, TRIANGLE_STRIP, TRIANGLE_FAN }
/** Handle of a cached pipeline (device.pipeline(state, label): the first label given wins); compared by identity. */
public interface Pipeline { PipelineState state(); String label(); int id(); }
```

- **Clé** : l'égalité du record (programme par identité, le reste par valeur ; le label n'en fait pas partie).
  `device.pipeline(state, label)` passe par une `ConcurrentHashMap` ; l'appelant crée ses pipelines une fois (ewol :
  texte, image, SVG, formes) et ne hache plus rien par dessin. `destroyLater(program)` retire du cache les pipelines
  du programme (détruits avec lui) : un rechargement de shader ne laisse rien derrière.
- **Formats hors de la clé** : Vulkan a besoin des formats des attachements à la création. Le backend spécialise un
  `Pipeline` par « disposition de passe » (formats couleur, format profondeur, échantillons ; la face avant, qui suit
  le retournement Y, est un état dynamique) au premier
  dessin, dans un cache persisté sur disque. GL ignore les formats.
- **Correspondance avec l'existant** : `ALPHA` = `blendFuncAuto` ; `CONSTANT_ALPHA` = `CombatRenderer.java:2249-2256` ;
  `DepthState(true, true, ALWAYS)` = `FogRenderer.java:228-231` ; `DepthBias(1, 1, 0)` = `ShadowMapResources.java:191-192`
  et les décalques (`CombatRenderer.java:2231-2232`) ; `PolygonMode.LINE` = eMapFactory.
- **Ce qui n'est pas dans l'état** : viewport, scissor, couleur de blend constant (dynamiques des deux côtés).

### 2.7 Sets de ressources : la convention, fondée sur l'inventaire

Inventaire des 102 fichiers de shaders (ewol 35, ege 18 + 16 dans les samples, dementia 13, eMapRender 10,
eMapFactory* 4, gale 2 + 4, plus l'include `ege/…/shadow/csm.glsl`) : aucun bloc uniforme aujourd'hui, 122 `mat4`,
30 `sampler2D`, un `samplerCube`, deux déclarations de `sampler2DShadow in_shadowMap[12]` (`csm.glsl:13`, inclus
par 4 shaders, et `dementia/…/terrain.frag`).

| Donnée (déclarations) | Change | Va dans | Taille |
|---|---|---|---|
| `in_matrixProjection`, `in_matrixView` (33 + 33) | par passe de vue (caméra, inset, cascade) | **set 0** bloc `View` | 128 o |
| ombres : `in_lightSpaceMatrix[12]`, `in_cascadeSplits[4]`, comptes, PCF (8 + 5) ; `in_shadowMap[12]` | par passe de vue (refait à chaque passe d'ombres) | **set 0** (`View` + binding 1, 12 textures, sampler `SHADOW`) | 1,0 Ko |
| soleils, ambiances, ciel, brouillard, temps (dementia : `in_toLight`, `in_skyAmbient`…, `in_dynamic[8]`, `sky.frag` 12, `fogComposite.frag` 19) | par frame ou passe | **set 0** | < 1 Ko |
| `in_textureBase` (15), `in_texID` (6), atlas, `Material` (ambiant, diffus, spéculaire, brillance : `loader3d/…/Material.java:29-32`) | par matériau | **set 1** (textures + bloc statique `BUFFER_BLOCK`) | < 64 o |
| `in_lights[8]` (struct `Light`, 80 o en std140) choisies **par entité** (`LightRender.java:36`) ou **par chunk** (`ComponentRenderTerrain.java:242-247`) (20) | par dessin | **set 2** bloc `Draw` (anneau) | 648 o |
| `in_matrixTransformation` et variantes (29 + 13), `in_colors`, `in_surfaceSet`, `EW_*` | par dessin | **push constants** | ≤ 96 o |

Pourquoi un set 2 : les push constants garantissent 128 o en Vulkan, et les 8 lumières d'un chunk ou d'une entité en
font 640. Les ranger dans une table de lumières de la frame (set 0) avec des index en push constants changerait la
logique de 20 shaders ; un bloc par dessin, pris dans l'anneau et lié par offset dynamique, les garde tels quels. C'est
aussi **exactement** là que `glslangValidator -R --sdub DrawUniforms 2 0` range les uniforms libres d'un shader
hérité (bloc `DrawUniforms`, set 2, binding 0 : mesuré, `lampPalette` = 22 uniforms, 1,8 Ko) : un même mécanisme sert la
transition et la cible. Coût : une copie ≤ 2 Ko par dessin et un offset dynamique.

Règles :

- set 0 binding 0 = bloc `View` (`RING_BLOCK`), set 2 binding 0 = bloc `Draw` (`RING_BLOCK`) ; le set 1 n'a que des
  textures et des blocs statiques. Aucun autre set. Le build refuse un shader qui s'en écarte.
- Le set 0 de la 3D (ege, eMapRender, dementia) est déclaré **une fois**, dans `gale:view_scene.glsl` inclus par tous :
  des dispositions identiques gardent le set 0 lié d'un pipeline à l'autre en Vulkan. ewol n'a pas de set 0 : une
  MVP pré-multipliée en push constants (la projection change par widget, `Widget.java:1302-1311`).
- Limites vérifiées au build : 16 textures par étage (pire cas `lampPalette` : 12 cartes + 1 = 13), bloc ≤ 16 Ko
  (pire cas mesuré : le bloc hérité de `lampPalette`, 1,8 Ko ; le `View` du terrain fait environ 1,1 Ko), push ≤ 128 o.
  `maxUniformBlockBytes` borne le **bloc lié** (sa taille dans la disposition), pas le buffer qui le contient : un buffer
  `UNIFORM` d'1 Mo portant des blocs de 256 o à des offsets alignés est valide.
- **Changer de pipeline change de disposition, et perturbe ce qui ne va plus** (comme GL et Vulkan) : `setPipeline` délie
  le set dont la disposition n'est pas celle du nouveau programme, le bloc `Draw` qui n'est pas le sien, les push constants
  d'une autre disposition. Rien n'est refusé à ce moment : l'appelant lie de nouveau ce qui a changé, et le **dessin**
  dit ce qui manque (`set 1 is not bound`, `the push constants ... were never set`). Une passe peut donc dessiner avec
  ewol puis une forme, ou deux matériaux, en ne re-liant que ce que la disposition a perturbé. Un set que le nouveau
  programme n'utilise pas (le set 2 d'un programme d'ewol) reste lié.
- **Un set ne survit pas à ses textures et buffers** : pas de cascade de destruction (contrairement aux pipelines, que le
  périphérique possède) ; `bindSet` et chaque dessin exigent vivants tous les membres du set (textures, buffers de
  blocs). Le propriétaire d'une cible redimensionnée refait ses sets (`RenderTarget.generation()`).
- Emplacements GL, calculés au build et écrits dans la réflexion : **unité de texture = 16 × set + binding** (un tableau
  de `n` textures prend `n` unités à partir de là), **point de bloc = 8 × set + binding** (le « rang » de la conception
  initiale dépendait des bindings utilisés, donc de l'étage : voir §5.2, R2.2). Stables d'un programme à l'autre : lier un
  set en GL ne dépend pas du programme courant.

```java
/** The resources bound to one set; made once (material) or when a target is resized. */
public interface ResourceSet extends GpuObject { SetLayout layout(); }
public sealed interface ResourceBinding permits ResourceBinding.Textures, ResourceBinding.Block, ResourceBinding.Ring {
	/** count textures (one for a plain sampler, 12 for in_shadowMap[12]) sampled through one sampler. */
	record Textures(int binding, List<GpuTexture> textures, Sampler sampler) implements ResourceBinding {}
	/** A static uniform block held in a UNIFORM buffer (material). */
	record Block(int binding, GpuBuffer buffer, long offset) implements ResourceBinding {}
	/** A block taken from the frame ring at each bindSet (View, Draw). */
	record Ring(int binding) implements ResourceBinding {}
}
```

### 2.8 Passes et cibles de rendu

```java
/** One pass: what is drawn into, how it starts and ends. No nesting, no copy inside, except for an interruptible pass (onInterrupt not null, R4.2b):
 *  a pass, copy, blit, mip chain, readback, debug group or upload that follows a copy of the same bytes or texels, asked while it is open, ends it
 *  (the backend stores and resolves), then calls onInterrupt (which may not open a pass; if the close and the callback both throw, the second
 *  exception is suppressed under the first). */
public record RenderPassDesc(String label, List<ColorAttachment> colors, DepthAttachment depth, PixelRect area, Runnable onInterrupt) {}
public record ColorAttachment(TextureView view, LoadOp load, StoreOp store, Color clearColor, TextureView resolveTo) {}
public record DepthAttachment(TextureView view, LoadOp load, StoreOp store, float clearDepth, TextureView resolveTo,
		DepthResolve resolveMode) {}
/** One mip level and one layer (a cube face, a cascade of an array). */
public record TextureView(GpuTexture texture, int mipLevel, int layer) {}
public enum LoadOp { LOAD, CLEAR, DONT_CARE }
public enum StoreOp { STORE, DONT_CARE }
/** ANY: one value between the min and the max of the samples (all a GL blit promises); the others are exact. */
public enum DepthResolve { ANY, SAMPLE_ZERO, MIN, MAX }
/** The window of the frame: colour and depth views, size, samples (4 today, ContextLWJGLAWT.java:192). */
public interface WindowTarget { TextureView color(); TextureView depth(); int width(); int height(); int samples(); }
/** Textures of a pass, made again at a new size; generation() tells the sets that sample them to be remade. */
public final class RenderTarget { /* create(device, desc), boolean ensureSize(w, h), color(i), depth(), generation() */ }
```

| Cas actuel | Avec l'API |
|---|---|
| Brouillard : couleur et profondeur MSAA puis blit (`SceneTarget.java:89-131`, `:152-163`) | une passe, couleur MSAA `COLOR_TARGET` seul (renderbuffer en GL) `resolveTo` la texture couleur, profondeur `resolveTo` la texture profondeur en `ANY` (ce que fait le blit d'aujourd'hui) |
| Silhouettes : R8 + profondeur (`PostProcessResources.java:140-175`) | `RenderTarget` R8 + DEPTH24, profondeur `StoreOp.DONT_CARE` |
| Cascades d'ombres (`ShadowMapResources.java:184-212`) | une passe par carte, profondeur seule, `CLEAR 1.0`, `STORE`, aucune couleur |
| Insets : effacement d'un rectangle au milieu de la fenêtre (`InsetRenderer.java:419-433`) | `pass.clearColor(rect, …)` et `pass.clearDepth(rect, 1)` dans la passe fenêtre |
| Arme en vue : profondeur effacée en cours de frame (`CombatRenderer.java:2311`) | `pass.clearDepth(area, 1)` |
| Redimensionnement (`PostProcessResources.ensureFbo`) | `RenderTarget.ensureSize` ; les anciennes textures partent par `destroyLater` ; une taille de 0 (fenêtre réduite) est ignorée, la cible garde sa taille |

Une passe hors écran ne peut pas s'ouvrir dans une autre. Un moteur qui en a besoin au milieu de la passe fenêtre
(ege dans un widget d'ewol) la ferme et la rouvre en `LOAD` : correct partout, presque gratuit sur un GPU de bureau.
R4 rangera ces passes dans une phase « hors écran » avant la passe fenêtre.

### 2.9 Les encodeurs

```java
/** Records the work of a frame: passes, copies, readbacks. GL runs each call at once. */
public interface CommandEncoder {
	RenderPassEncoder beginPass(final RenderPassDesc desc);
	void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset, final long size);
	void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y);
	/** Scaled copy between two single-sample textures (a multisample source goes through a pass resolve). */
	void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect, final Filter filter);
	void generateMipmaps(final GpuTexture texture);
	/** Read pixels back, rows top-down; ready at the end of the frame (at once in GL). */
	ReadbackTicket readback(final TextureView source, final PixelRect rect);
	void pushDebugGroup(final String label);
	void popDebugGroup();
}
/** Draws inside one pass; close() ends the pass (store, resolve). */
public interface RenderPassEncoder extends AutoCloseable {
	void setPipeline(final Pipeline pipeline);
	void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset);
	void setVertexBuffer(final int binding, final TransientSlice slice);
	void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type);
	void setIndexBuffer(final TransientSlice slice, final IndexType type);
	void bindSet(final int set, final ResourceSet resources);
	/** Bind a set whose binding 0 is a RING_BLOCK: the data goes to the ring at each draw (reused if version() is unchanged). */
	void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock);
	/** Shortcut for set 2: the Draw block of the next draws. */
	void setDrawUniforms(final UniformData block);
	void pushConstants(final UniformData values);
	void setViewport(final PixelRect rect);
	void setScissor(final PixelRect rect);          // inside the pass area (RenderPassDesc.area, else the attachments)
	void setBlendConstant(final float r, final float g, final float b, final float a);
	void clearColor(final PixelRect rect, final int attachment, final Color color);   // rect inside the pass area
	void clearDepth(final PixelRect rect, final float depth);                         // rect inside the pass area
	void draw(final int vertexCount, final int firstVertex);
	void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex);
	@Override
	void close();
}
public interface ReadbackTicket { boolean isReady(); PixelData await(); }
/** Pixels read back: rows top-down, whatever the backend. */
public record PixelData(int width, int height, TextureFormat format, byte[] data) {}
```

`PixelRect` (déplacé de `backend3d` vers `render`) est en pixels, **origine en bas à gauche**, comme GL et ewol ;
le backend Vulkan convertit. Une validation commune aux backends (dans `render`, utilisée par GL, null et Vulkan)
refuse : dessin sans pipeline, `bindSet` d'une disposition incompatible, copie dans une passe, passe imbriquée, objet
détruit, texture échantillonnée qui est aussi attachée à la passe.

### 2.10 Frame, destruction différée, threads, erreurs

```java
/** One frame: its window, its encoder, its ring. close() submits (and presents in Vulkan). */
public interface Frame extends AutoCloseable {
	long index();
	WindowTarget window();
	CommandEncoder encoder();
	TransientSlice transientVertices(final long bytes);
	TransientSlice transientIndices(final long bytes);
	TransientSlice transientUniforms(final long bytes);
	/** FrameCapture: the window is read before it is presented, the consumer runs on the render thread, no later than the
	 * return of the next beginFrame, and before onDestroy at the latest (a late backend flushes at shutdown). */
	void captureWindow(final Consumer<PixelData> consumer);
	@Override
	void close();
}
```

**Cycle.** `GaleContext` remplace le corps de `GaleContext.java:424-475` par : `beginFrame()` (attend la fence du
créneau, détruit ce qui est retiré, recycle sa région d'anneau) ; `resourceManager.updateContext()` (les uploads) ;
`application.onDraw(context)`, où `context.frame()` (`getFrame()`, R2.5) donne la frame aux appelants migrés ; `FrameCapture` par
`captureWindow` ; `close()` (GL : `glFenceSync` du créneau ; Vulkan : soumission et présentation). L'échange des
tampons reste à la surface (§6). **Contrat de `captureWindow`** : le consommateur tourne sur le fil de rendu (GUI), une fois la
frame fermée, au plus tard quand le `beginFrame` suivant rend la main ; un backend qui livre tard (Vulkan, à l'attente de la
fence d'une frame suivante) vide les captures en attente à l'arrêt du device, avant `onDestroy` : par `RenderDevice.flushCaptures()`
(R6.3, sans effet par défaut), que `GaleContext` appelle à la fin de l'application avant `onPause`, `onStop` et `onDestroy`, et
par son `close()`. GL livre dans le `close()` de la même frame. Un appelant ne compte sur rien de plus tôt, ni sur un appel après `onDestroy`. **Deux frames en vol**, y compris en GL : c'est l'anneau persistant qui l'exige, et
GL rejoue ainsi le comportement de Vulkan. Une frame n'existe que si gale dessine (`needRedraw`) ; des uploads hors
frame partent avec la suivante, ou à la fermeture.

**Destruction.** Un objet n'est détruit que par `destroyLater`, exécuté quand la frame `index + framesInFlight`
commence. `Resource.release()` reste valable **depuis n'importe quel thread** : à 0, `cleanUp()` appelle
`destroyLater` pour ses objets, qui s'empile dans une file concurrente ; un `destroyLater` après `close()` du périphérique est sans effet (tout est déjà détruit), et celui d'un pipeline le retire du cache (la demande suivante du même état en construit un neuf). Cela remplace, pour les objets GPU, la liste
`resourceListToDestroy` et la branche « contexte présent ou non » de `ResourceManager.java:209-229` ;
`runOnGlThread` reste pour le reste. La perte de contexte (rechargement de toutes les ressources) ne change pas.

| Appel | Thread |
|---|---|
| `capabilities()`, `destroyLater`, `Resource.release()`, `FrameCapture.request`, construire des descriptions et des `UniformData`, remplir des tableaux | tous |
| tout le reste de `RenderDevice`, `Frame`, les encodeurs, l'écriture d'une `TransientSlice` | le thread de rendu (aujourd'hui l'EDT, `ContextLWJGLAWT.java:677-689` ; plus tard un thread dédié avec SDL3), vérifié : `IllegalStateException` |

| Erreur | Traitement |
|---|---|
| mauvais usage de l'API (thread, état de l'encodeur, objet détruit, règle d'upload) | `IllegalStateException` / `IllegalArgumentException`, la même validation pour tous les backends |
| création impossible (édition de liens, framebuffer incomplet, mémoire, format absent des capacités) | `RenderException` (non vérifiée) avec le label et le journal du pilote |
| périphérique perdu | `DeviceLostException extends RenderException` : `GaleContext` la traite comme une perte de contexte |
| erreurs du pilote | `-Dgale.debug=true` : `KHR_debug` synchrone en GL, couches de validation en Vulkan, journalisées avec la pile ; plus de `glGetError` après chaque appel |

## 3. Correspondance GL / Vulkan, et les pièges

| Notion | Backend GL (4.5, DSA) | Backend Vulkan (1.3, FFM) | Pièges |
|---|---|---|---|
| périphérique | contexte AWT compatibilité (llvmpipe : 4.6 compat) ; refuse < 4.5 | instance, device, allocateur Java par blocs | rester en profil **compatibilité** tant que des shaders sans `#version` vivent |
| buffers | `glCreateBuffers` + `glNamedBufferStorage` ; anneau persistant cohérent + fences | `VkBuffer` local + staging ; anneau host-visible | alignement des offsets de blocs (`uniformOffsetAlignment`, ≤ 256) ; règle d'upload §2.2 |
| textures | `glCreateTextures` + `glTextureStorage2D` + `glTextureSubImage2D` (UNPACK_ALIGNMENT 1) ; renderbuffer si pas `SAMPLED` | `VkImage` + vue ; staging | **RGB8 → RGBA8** ; **DEPTH24 souvent absent (AMD) → D32F** ; mips : `glGenerateMipmap` contre une chaîne de `vkCmdBlitImage` (images légèrement différentes) |
| transitions | aucune | layout de repos `SHADER_READ_ONLY` pour une texture `SAMPLED`, `ATTACHMENT` pour une cible seule (MSAA, profondeur non lue) ; transitions seulement à `beginPass`, `close()` de la passe et upload | jamais de barrière dans une passe ; une cible échantillonnée doit être fermée avant |
| cube map | `GL_TEXTURE_CUBE_MAP` | image 6 couches, `CUBE_COMPATIBLE` | même ordre des faces |
| samplers | `glCreateSamplers` + `glBindSampler` | `VkSampler` | un sampler lié **masque** les paramètres de la texture : délier à la fin de la passe (§4) ; `sampler2DShadow` exige un sampler qui compare (GL : résultat indéfini, Vulkan : erreur de validation) |
| sommets | un VAO par `VertexLayout` (`glVertexArrayAttribFormat` / `AttribIFormat`), buffers liés au dessin | *vertex input state* + `vkCmdBindVertexBuffers` | attributs entiers ; index 8 bits convertis |
| programmes | natif : GLSL 4.50 de SPIRV-Cross ; hérité : source GLSL 400 | `VkShaderModule`, *pipeline layout* depuis la réflexion | push constants en GL = `uniform struct` mis à jour membre par membre (`glProgramUniform*`) |
| pipeline | bloc d'état comparé au suivi d'état au dessin | `VkPipeline` par état × disposition de passe ; profondeur, cull et face avant en **état dynamique** (1.3) | création paresseuse = à-coup : cache disque (`VkPipelineCache`) ; `PolygonMode.LINE` demande `fillModeNonSolid` ; largeur ≠ 1 demande `wideLines` ; pas de QUAD ni LINE_LOOP |
| depth bias | `glPolygonOffset(slope, constant)` | `depthBiasEnable` + `vkCmdSetDepthBias` | l'unité dépend du format : D32F au lieu de D24 change le biais des ombres |
| blend | `glBlendFuncSeparate`, `glBlendColor` | *blend attachment state*, `vkCmdSetBlendConstants` | `ALPHA` garde les facteurs sur l'alpha comme `blendFuncAuto` (sinon les cibles RGBA relues divergent) |
| sets | unités et points fixes (§2.7) ; `glBindTextureUnit`, `glBindBufferRange` diffés | dispositions en cache ; sets de matériau dans des pools durables ; `View` et `Draw` en `UNIFORM_BUFFER_DYNAMIC` | pool épuisé → nouveau pool ; un tableau de samplers s'indexe par constante (déjà le cas : `terrain.frag` `shadowSample`) |
| passes | FBO en cache par attachements ; `CLEAR` = `glClearNamedFramebuffer` ; `DONT_CARE` = `glInvalidateNamedFramebufferData` ; résolution = `glBlitNamedFramebuffer` à la fermeture ; pour l'effacement et la résolution, scissor coupé et masques forcés, puis remis | `vkCmdBeginRendering`, `resolveImageView` + `resolveMode` | résolution de profondeur : GL ne promet qu'une valeur entre min et max (`ANY`) ; Vulkan fait `ANY` en `SAMPLE_ZERO`, `MIN`/`MAX` selon les capacités |
| fenêtre | framebuffer 0, MSAA 4, sans sRGB | swapchain **B8G8R8A8_UNORM** (pas sRGB, comme GL) + couleur et profondeur MSAA implicites résolues à la fin ; `IMMEDIATE`/`MAILBOX` (vsync coupée aujourd'hui) | recréation au redimensionnement ; usage `TRANSFER_SRC` pour la capture |
| Y | rien | fenêtre : viewport de **hauteur négative** ; hors écran : pas de retournement, face avant inversée par état dynamique (§7) | `gl_FragCoord.y` diffère dans la passe fenêtre |
| profondeur | `glClipControl` dans l'état appliqué au dessin : `ZERO_TO_ONE` pour l'API, `NEGATIVE_ONE_TO_ONE` pour la façade | natif | projections « ZO » pour les appelants migrés |
| viewport, scissor | `glViewport`, `glScissor` | `vkCmdSetViewport/Scissor`, Y converti pour la fenêtre | un scissor reste dans la zone de la passe : `PassRules` refuse le reste, sur tous les backends (Vulkan ne peut rien dessiner hors de sa zone, GL écrirait) |
| effacement d'un rectangle | `glScissor` + `glClear`, masques forcés puis remis | `vkCmdClearAttachments` | même règle : un rectangle hors de la zone de la passe est refusé ; GL ignore l'effacement de profondeur si `depthMask` est faux |
| relecture | `glReadPixels` synchrone, retourné | copie vers un buffer hôte, attente de la fence | réservée aux tests et à la capture |
| destruction | différée aussi (GL pourrait détruire tout de suite) | après la fence | — |
| varyings | — | `maxVertexOutputComponents` ≥ 64 seulement | `lampPalette` utilisait 26 emplacements ; depuis la revue de R4.5c, 12 (les positions en espace lumière sont calculées par le fragment), sous les 16 garantis. Gale ne vérifie pas la limite |

## 4. Coexistence pendant la migration (R2 → R4)

**Un contexte, un suivi d'état.** Le `GlState` vivant (`GlState.java:29`) passe sous la propriété du backend GL
(`GlStateCache`), complété de ce que l'API touche : sampler par unité, plages de blocs, VAO, `glClipControl`, masque
couleur, alignement de lecture des pixels. La façade et le backend écrivent tous deux à travers lui ; rien n'est relu
par `glGet`. Les objets sont créés en DSA : créer ou remplir un buffer ou une texture ne touche aucun point de liaison
de la façade. Seul l'état de stockage des pixels est global : la façade le pose sans le suivre
(`OpenGL.java:2200`, `ResourceTexture.java:220`), le backend pose donc `UNPACK_ALIGNMENT` à chaque upload.

**Les dessins de l'API** appliquent leur état (pipeline, sets, dynamique, `glClipControl` en [0, 1], samplers)
**au moment du dessin, par différence avec le suivi**. Ce que du code hérité a changé entre deux dessins de l'API est
donc corrigé. **Les dessins de la façade** font de même pour les deux états qu'elle ne connaissait pas : ils
demandent `glClipControl` en [-1, 1] et aucun sampler sur les unités où l'API en a posé (le suivi sait lesquelles).
Sans cela, un dessin hérité dans une passe de l'API perdrait sa moitié proche au clipping, écrirait une profondeur
fausse dans le tampon partagé, et lirait ses textures à travers un sampler de l'API (un sampler qui compare sur un
`sampler2D` : résultat indéfini). Les drapeaux de la façade
gardent leurs deux ensembles (demandés, appliqués : `doc/API.md`) : un dessin de l'API change les « appliqués », le
prochain dessin de la façade réapplique ce qu'elle demande, comme aujourd'hui (`OpenGL.java:1555`).

**Fermer une passe restaure.** Le code hérité suppose que son état persiste (programme, blend, viewport, textures sur
les unités 2 et plus : `ComponentRenderTerrain.java:171-176`). `beginPass` prend donc un instantané du suivi et
`close()` remet ce qui diffère (la mécanique de `StateScope`) et le VAO 0 ; `glClipControl` et les samplers n'ont
pas besoin d'être remis, le prochain dessin de la façade les demande.

**Entrelacement.** Les deux sens sont permis, ce qui autorise une migration par le bas et par le haut :

- *du code hérité dans une passe de l'API* (le propriétaire de la passe est migré, son contenu pas encore : la passe
  d'ombres migrée et les lanceurs d'ombre encore en façade) : permis, sauf lier un autre framebuffer, que la façade
  refuse tant qu'une passe est ouverte (`IllegalStateException`) ;
- *un appelant migré appelé par du code hérité* (le ciel, dessiné dans le framebuffer qu'a lié la scène) :
  `GlInterop.currentTarget()` rend la cible liée par la façade (framebuffer, taille, format, échantillons, viewport,
  test et boîte de scissor, `clip()`) pour ouvrir une passe en `LOAD`/`STORE` ; la passe appartient au code qui dessine la vue,
  le migré y dessine (dementia `ViewPass`, « R4 pré-pilote » au §8) ;
- *textures partagées* : `GlInterop.glName(GpuTexture)` (un récepteur hérité échantillonne une carte d'ombre créée
  par l'API : la texture reçoit aussi les paramètres de son sampler par défaut, car la façade n'a pas de samplers) et
  `GlInterop.wrap(int, TextureDesc)` (l'inverse).

`GlInterop` (`render.gl`) est le seul pont. Il est `@Deprecated` dès sa création et compté par un cliquet.

**Ce que devient la façade.** Elle n'est **pas** réécrite par-dessus l'API abstraite : ce serait écrire un émulateur
de GL (état global, uniforms persistants, identifiants `int`, passes implicites) au-dessus d'un modèle Vulkan émulé
par GL, pour un seul bénéfice, la faire tourner sous Vulkan, que la décision écarte. Elle devient une couche mince du
backend GL : son suivi d'état est celui du backend, son application des drapeaux est le code qu'utilisent les
pipelines, ses ressources (`getRendererId()` et consorts) passent par `GlInterop`. Elle est `@Deprecated` et
disparaît à la fin de R4 avec `GlInterop`. Cela change la puce « Réécrire la façade OpenGL par-dessus l'API » du lot
R2 du plan (question Q1).

**Vulkan.** Le backend Vulkan ne peut pas faire tourner la façade ni `GlInterop`. Garde-fous :

1. son fournisseur n'est enregistré (`ServiceLoader`) qu'à partir de R6 ;
2. sous Vulkan, toute entrée de la façade et de `GlInterop` lève
   `IllegalStateException("OpenGL facade used under backend vulkan")` (`backend3d.FacadeMode`, testé dans chaque point
   d'entrée : voir les faits de R2.8) : pas de dessin faux en silence. Sous le backend null, la façade ne fait rien (ses
   accesseurs rendent l'état suivi) : les tests sans écran d'ewol ou de dementia tournent dès R2 ;
3. trois cliquets par module : imports LWJGL (déjà 0), sites d'appel `OpenGL.` et `GlInterop.` (décroissants) ;
   Vulkan devient le défaut (R6bis) quand ils sont tous à 0 ;
4. `render-api-check` n'utilise que l'API : c'est le banc de mise au point de Vulkan dès le premier jour de R6, bien
   avant que le jeu soit migré.

## 5. La chaîne de shaders

### 5.1 Sources et dialectes

- Les sources restent où elles sont : `src/resources/resources/<lib>/data/**.vert|.frag`, includes en `.glsl`. Les
  URI ne changent pas : `new Uri("DATA", "sky/sky.vert", "dementia")`, `"THEME:shape/aaRenderShape.vert?lib=ewol"`
  dans les JSON de thème d'ewol.
- **Natif** : le fichier commence par `#version 450`. Il déclare ses sets, ses push constants et les emplacements de
  ses varyings. **Hérité** : tout autre en-tête (aujourd'hui 76 fichiers en `#version 400 core` et 26 sans
  `#version`, ces derniers tous dans ewol).
- Include : `#include "lib:chemin"` (`#include "gale:view_scene.glsl"`, `#include "ege:shadow/csm.glsl"`), résolu
  comme un `Uri("DATA", chemin, lib)` sur le classpath du module. L'expansion d'`ege/shader/ShaderAssembler.java`
  (avec ses `#line`) passe dans gale ; ege garde une délégation. La forme sans `lib:` reste lue comme aujourd'hui.

```glsl
#version 450
#include "gale:view_scene.glsl"          // set 0 : bloc View (binding 0) + in_shadowMap[12] (binding 1)
struct Light { vec3 color; vec3 position; vec3 attenuation; vec3 direction; float cutoffCos; float cutoffCosInner; float range; };
layout(set = 2, binding = 0) uniform Draw { Light in_lights[8]; int in_sunCount; int in_lightCount; };
layout(push_constant) uniform Push { mat4 in_matrixTransformation; };
layout(location = 0) in vec4 io_color;
layout(location = 0) out vec4 out_Color;
```

### 5.2 L'étape de build

`org.atriasoft.gale.render.shader.ShaderBuild` (Java, dans gale), lancé par `exec-maven-plugin` (`exec`, phase
`compile` (derrière le compilateur, voir les faits plus bas), `java -Xmx256m`, classpath du module : les includes d'ege sont trouvés depuis eMapRender et
dementia). Pour chaque étage natif `X.vert` :

1. expansion des includes (avec des `#line N`, sans nom de fichier : voir les faits plus bas), puis `glslc -fshader-stage=vert --target-env=vulkan1.3 -O0`
   → `X.vert.spv` (`-O0` : même arithmétique que le source, pour les images au pixel) ;
2. `spirv-cross --reflect` → réflexion normalisée `X.vert.refl.json` (§2.5), avec les `glSlot` ;
3. copie du SPIR-V dont les `Binding` sont remplacés par les `glSlot`, puis `spirv-cross --version 450 --no-es`
   → `X.vert.gl` (le GLSL du backend GL, sets effacés, bindings uniques) ;
4. vérifications : sets 0 à 2, blocs `View`/`Draw` à leur place, set 0 égal à une disposition déclarée, push ≤ 128 o,
   bloc ≤ 16 Ko, ≤ 16 textures par étage, noms uniques par programme, varyings avec emplacement.

Les sorties vont dans `target/classes`, **à côté du source et sous le même chemin** : `loadProgram(uriVert, uriFrag)`
cherche `uri + ".spv"` ; trouvé, le programme est natif ; absent, il est hérité (GL seulement). Rien n'est commis :
seuls les sources le sont. Une empreinte du source dans la réflexion rend l'étape incrémentale. Il faut `glslc`
(installé) et **`spirv-cross`** (paquet `extra/spirv-cross`, absent aujourd'hui) : le build échoue sinon, avec la
commande d'installation dans le message (question Q4).

Le programme est l'union des deux étages : sets fusionnés (même binding dans les deux étages = même type exigé),
push constants communes, sorties du vertex et entrées du fragment comparées par emplacement au chargement.

**R2.2, faits (2026-12-03).** `org.atriasoft.gale.render.shader` : `ShaderBuild`, `SpirvCrossReflection` (lecteur du JSON brut
de spirv-cross), `ReflectionJson` (le fichier `.refl.json`, lecture et écriture), `ProgramLinker` (deux étages → `ProgramReflection`,
à l'usage des backends), `ShaderRules`, `SpirvBindings`, `ShaderIncludes` (déplacé d'ege), `ViewScene` (le set 0 côté Java), `ShaderLint`.
Ce que spirv-cross a montré en vrai, et le choix fait :

- **Sorties** : `X.vert.spv`, `X.vert.refl.json`, `X.vert.gl`, à côté du source sous le même chemin (`target/classes`, rien de commis) ;
  une empreinte (source assemblé + version du format) rend l'étape incrémentale. Un étage `.vert` et un `.frag` de même nom sont liés
  (`ProgramLinker`) au build : varyings, sets et push constants doivent s'accorder. Les `shaders.pairs` des autres paires viennent avec R4.
- **Réflexion** : `spirv-cross X.spv --reflect` (le fichier d'abord, l'option ensuite). Il ne donne **aucune taille de structure**, une
  `block_size` qui s'arrête à la fin du dernier membre (non arrondie), et **aucune taille pour les push constants** ; les noms de blocs sont ceux
  du source (`View`, `Draw`), les push constants ont le nom de leur type (`Push`). Le lecteur calcule la taille d'une structure selon le
  packing (std140 pour les blocs : arrondie à 16, `Light` = 80 et non 72 ; std430 pour les push constants : arrondie à l'alignement le plus
  grand) et celle d'un bloc (fin de son dernier membre, au moins `block_size`) : le `BlockLayout` réfléchi est `equals` à celui du
  `builder`. Un tableau de structures dont la foulée n'est pas cette taille est refusé (un autre packing a été déclaré). Refusés aussi, avec le
  nom fautif : SSBO, images, textures et samplers séparés, samplers entiers, matrices `row_major`, tableaux de tableaux ou de blocs, types hors
  `UniformType`, `in`/`out` sans `layout(location)`. Tout ce qui est déclaré est réfléchi, utilisé ou non (`-O0` garde les déclarations) : le
  `View` et `in_shadowMap` apparaissent dans le vertex shader qui n'échantillonne pas les cartes.
- **Emplacements GL** : *écart avec §2.7*. Le rang parmi les bindings **utilisés** dépend de l'étage (un étage ne rapporte que ce qu'il
  déclare) et du programme, ce qui casse « lier un set ne dépend pas du programme courant ». Les emplacements sont donc une fonction du set et
  du binding seuls : **point de bloc = 8 × set + binding** (binding < 8), **unité de texture = 16 × set + binding**, un tableau de `n`
  textures prend les unités `binding` à `binding + n − 1` (le binding suivant du set les laisse libres, vérifié à l'édition de liens :
  `ProgramLinker`). `in_shadowMap` (set 0, binding 1, 12 cartes) occupe les unités 1 à 12 ; set 1 : 16 + binding ; `Draw` : point 16.
- **SPIR-V pour GL** : les `Binding` sont remplacés par les emplacements et les `DescriptorSet` mis à 0 (`SpirvBindings`, une réécriture de
  mots du module), puis `spirv-cross --version 450 --no-es`. Les blocs sont émis `layout(binding = N, std140) uniform View { … } _NN;` (nom de bloc
  = nom du source, donc `glGetUniformBlockIndex("Draw")` marche) ; les samplers `layout(binding = N) uniform sampler2D in_textureBase;`.
- **Push constants en GL** : spirv-cross les écrit en `struct Push {…}; uniform Push _87;`, un nom différent à chaque étage (`_34`, `_87`)
  alors que GL les lierait comme deux uniforms distincts. L'outil renomme l'instance en **`gale_push`** dans les deux étages : le backend GL
  pose `glProgramUniform*` sur `gale_push.in_colors`, `gale_push.in_weights[1]` (nom du membre de la réflexion, préfixé), les matrices en
  colonnes. Les valeurs de `UniformData` (std430) sont dépaquetées membre par membre par le backend (R2.3).
- **Phase Maven** (révisé le 2026-12-03) : l'exécution `shader-build` (exec-maven-plugin 3.6.3, `exec` + `java -Xmx256m`) est liée à **`compile`**, déclarée
  après le compilateur dans le pom (les plugins d'une phase s'exécutent dans l'ordre du pom) : `mvn compile exec:java`, `mvn test` (le classpath de
  test) et toute phase suivante trouvent les sorties, ce que `prepare-package` ne donnait pas (sorties périmées ou absentes sous `target/classes`).
  `mvn test` ne *demande* pourtant ni `glslc` ni `spirv-cross` : l'outil sort aussitôt, sans les chercher, quand les ressources principales du module
  n'ont aucun shader natif. C'est pourquoi l'échantillon de gale (`sample/litShadow.*`) est une **ressource de test**
  (`src/test/resources/resources/gale/data/sample`) : le jar de gale n'a aucun shader natif et s'installe, `init-maven-repo.sh` compris, sur une
  machine sans les outils. Un module qui a des shaders natifs les exige à chaque build ; sans eux, `mvn -Dexec.skip=true` saute l'étape (les shaders
  natifs n'ont alors pas de sorties) ; le message d'erreur le dit. Une exécution `shader-check` (`exec:java` de `ShaderCheck`, dans la JVM de Maven : elle ne fait que lancer chaque outil avec son option de version) vérifie les outils avant la compilation quand le module a des shaders natifs (dementia la lie à `validate`) : l'échec arrive en 0,5 s, et le message (outil manquant, comment l'installer, le désigner ou sauter l'étape) termine la sortie de Maven, dans la ligne `Failed to execute goal`, au lieu d'être enfoui dans la sortie de `shader-build`. Celle de gale, liée à `compile` (le code de `ShaderCheck` n'existe pas avant), ne peut pas échouer tant que gale n'a pas de shader natif. Les outils se désignent par `-Dgale.glslc=CHEMIN -Dgale.spirvcross=CHEMIN` (le
  pom les transmet à la JVM lancée, avec `glslc` et `spirv-cross` par défaut). L'outil supprime les sorties d'un shader supprimé, renommé ou redevenu
  hérité, et celles d'un étage qui échoue (elles feraient tourner son ancien code). Le classpath est celui du module : les includes `lib:chemin` sont
  cherchés dans ses sources puis sur le classpath (`resources/<lib>/data/<chemin>`). `--default-library` donne la bibliothèque d'un include sans
  `lib:` (celle du shader sinon ; ege passe `ege`).
- **À jour** (révisé le 2026-12-03) : un étage a quatre sorties (`.spv`, `.refl.json`, `.gl`, `.chain`). Il est conservé quand l'empreinte du source
  assemblé (`ShaderBuild.sourceHash`, celle que le chargeur GL recalcule pour détecter des sorties périmées) **et** l'empreinte de la chaîne
  (`.chain` : `CHAIN_VERSION` à incrémenter à la main quand le schéma des emplacements, le renommage des push constants, la normalisation du
  lecteur ou les règles changent, plus les constantes de `GlSlots`, `gale_push` et les lignes `--version` de `glslc` et de `spirv-cross`) sont celles
  du moment. Un étage à jour repasse quand même par `ShaderRules` (des règles qui changent le refusent sans reconstruire).
- **Includes** (révisé le 2026-12-03) : un include sans `lib:` se lit dans la bibliothèque du fichier qui l'inclut (le shader : celle de son `Uri` ou la
  bibliothèque par défaut donnée par l'appelant ; un fichier inclus : celle d'où il vient), pas dans celle du shader. `"shadow/csm.glsl"` d'un shader
  d'ege reste donc dans ege (`ShaderAssembler` passe `ege`). `#line` : numéro seul, **pas de nom de fichier** (écart avec le plan initial :
  `#line N "fichier"` demande `GL_GOOGLE_cpp_style_line_directive`, que `glslc` accepte mais que tous les pilotes du chemin hérité n'ont pas, et le texte
  doit être le même pour l'outil et pour le chargeur qui en compare l'empreinte).
- **Push constants en GL, précision** : l'outil ne renomme que la déclaration (`uniform Push NAME;`) et les usages `NAME.membre` ; un membre qui porte
  le nom de l'instance (`uniform Push { mat4 pc; } pc;`) est refusé avec un message qui le dit.
- **Pour R4 (décomptes des textures)** : à `-O0` toute ressource déclarée est réfléchie, utilisée ou non. Un étage qui inclut `view_scene.glsl`
  compte donc déjà les 12 `in_shadowMap` du set 0, soit 12 des 16 textures par étage : il ne reste que **4 textures de set 1**. Les shaders
  du terrain et des matériaux devront les compter avant leur portage. Et `in_shadowMap[cascade]` est un indexage **dynamique** d'un tableau de
  samplers : Vulkan l'exige derrière la capacité `shaderSampledImageArrayDynamicIndexing` (à vérifier dans les capacités du périphérique en R6,
  sinon dérouler en `switch`).
- **`gale:view_scene.glsl`** déclare le set 0 (bloc `View` : `in_matrixProjection`, `in_matrixView`, `in_lightSpaceMatrix[12]`, `in_cascadeSplits[4]`,
  `in_shadowCasterCount`, `in_cascadeCount`, `in_pcfHalfKernel`, 972 o, plus `in_shadowMap[12]` binding 1). `ViewScene` en est le double Java ;
  le build refuse un set 0 qui s'en écarte. Ce que les modules ajoutent à la vue (soleils, brouillard) se décidera avec leur portage (R4).
- **Échantillon** : `gale/data/sample/litShadow.vert/.frag`, en ressources de test (set 0 + set 1 : 2D, tableau 2D et cube + bloc statique + set 2 : `Light[8]` + push
  constants std430) ; sa réflexion réelle est committée en fixture de test (`src/test/resources/.../sample`, `tools/refresh-shader-fixtures.sh` ; `tools/gl-device-check.sh` le construit lui-même dans `target/gl-device-check/shaders`).
- `SetLayout` refuse désormais un `RING_BLOCK` à un binding autre que 0.
- **Lint** (`ShaderLint`, `tools/shader-lint.sh`, `doc/SHADER_LINT.md` en anglais, engendré) : 102 shaders hérités classés « mécanique » ou « à soigner »,
  avec la compilation Vulkan telle quelle par glslang ; n'échoue jamais le build.

### 5.3 Les shaders hérités dans le build

Ils ne produisent rien en R2 : ils sont **vérifiés** par
`glslangValidator -V -R --amb --aml --sdub DrawUniforms 2 0 --rsb 1 -l` par paire (une paire
= même nom de base ; une courte liste `shaders.pairs` par module pour les autres : `fullscreenQuad.vert` + `outline`,
`maskOverlay`, `debugDepth` ; `fogComposite.vert` + `fogCopy.frag` ; `aaRenderShapeScale.vert` + `aaRenderShape.frag`).
C'est ce que fait déjà `TerrainShaderAssemblyTest`, étendu à tout. Mesuré sur l'existant (prototype du 2026-12-02,
glslang 16.6, glslc 2026.4) :

| Module | Paires | Compilent telles quelles | Échecs |
|---|---|---|---|
| ege (+ samples), eMapRender, dementia, eMapFactory*, gale | 35 | 35 (SPIR-V Vulkan 1.3 valide, `spirv-val`) | — |
| ewol | 17 | 2 (`color3`, `aaRenderShape`) | 15 : 13 sans `#version` (`attribute`, `varying`), 2 en 400 avec `texture2D`/`gl_FragColor` (`text`, `textured3D`) |

La même commande produit, au besoin, un SPIR-V Vulkan pour un shader hérité (uniforms libres dans le bloc
`DrawUniforms` du set 2 par `--sdub`, samplers en set 1 par `--rsb 1` ; sans ces options, `-R` met tout en set 0
dans `gl_DefaultUniformBlock`) : c'est la roue de secours si un shader hérité devait tourner sous Vulkan avant d'être
porté. Pas en R2.

### 5.4 Le dialecte hérité sur GL

`loadProgram` sur un shader hérité compile le source comme `ResourceProgram` aujourd'hui (même texte : 0 px garanti)
et construit la réflexion par introspection GL (`glGetActiveUniform`) : uniforms libres = bloc `Draw` (set 2),
samplers = set 1 dans l'ordre de déclaration. Un appelant peut donc **passer à l'encodeur sans porter ses shaders**,
puis les porter ensuite (question Q5). Les uniforms libres sont posés par `glProgramUniform*`, seulement ceux qui ont
changé.

### 5.5 Portage des shaders existants

| Groupe | Fichiers | Travail |
|---|---|---|
| mécanique : uniforms libres → `View`/`Draw`/push, emplacements des varyings, `#version 450` | ege 15 (+ samples), eMapRender 9, dementia 6, eMapFactory* 4, gale 2 | scriptable ; les noms restent |
| récepteurs d'ombres : `projCoords = projCoords * 0.5 + 0.5` devient `xy` seulement en [0, 1] | `eMapRender/…/terrain.frag:92`, dementia `terrain.frag:182`, `lampPalette.frag:181`, `surface.frag:166`, ege `lab/labLit.frag:62` | avec la passe d'ombres en [0, 1] |
| brouillard : profondeur → position (`fogComposite.frag:160`, `depth * 2.0 - 1.0`), `gl_FragDepth` (`:158`), bruit sur `gl_FragCoord` (`:193`) | 2 | avec `SceneTarget` |
| ciel et skybox : `z = 1` (`sky.frag:59`) et `xyww` (`skybox.vert:20`) valent le plan lointain dans les deux conventions | 4 | rien de spécial |
| ewol : dialecte (`attribute`/`varying`/`gl_FragColor`/`texture2D`, `#ifdef GL_ES`) | 16 (les morts, `theme/shape/round/*` et le `simple3D` d'ewol, sont déjà supprimés) | réécrits avec la refonte d'ewol |

## 6. Fenêtre et backend de rendu

```java
/** A window system: AWT now, SDL3 later, headless for the tests. Found by ServiceLoader, -Dgale.window. */
public interface WindowBackend extends AutoCloseable {
	String name();
	/** Open the window for one render API; events go to the listener (GaleContext). */
	void open(final WindowConfig config, final RenderApi api, final WindowListener listener);
	/** What the render backend draws into. */
	RenderSurface surface();
	/** Pump the events and call the driver when a frame is due, until close. */
	void run(final FrameDriver driver);
	void setTitle(final String title);
	void setSize(final Vector2i size);
	void setCursor(final Cursor cursor);
	Vector2i framebufferSize();
}
public enum RenderApi { OPENGL, VULKAN, NONE }
/** GL: run a frame with the context current, then swap (AWTGLCanvas, SDL_GL_*). */
public interface GlSurface extends RenderSurface { void runFrame(final Runnable frame); long getProcAddress(final String name); int samples(); }
/** Vulkan: extensions to enable, surface made from the instance (SDL_Vulkan_CreateSurface, AWTVKCanvas). */
public interface VulkanSurface extends RenderSurface { List<String> instanceExtensions(); long createSurface(final MemorySegment instance); }
/** A render backend: -Dgale.backend=gl|vulkan|null; a failed creation falls back to the next one (never to null). */
public interface RenderBackendProvider { String name(); int priority(); RenderApi api(); RenderDevice create(final WindowBackend window); }
```

- **Choix** : `Gale.run` (aujourd'hui `ContextLWJGLAWT.create` en dur, `Gale.java:50`) lit `gale.backend`, choisit le
  fournisseur, ouvre la fenêtre `gale.window` pour son `RenderApi`, puis crée le périphérique sur la surface. Défauts
  en R2 : `gl` et `awt`. `-Dgale.backend=null` implique la fenêtre `headless`.
- **AWT** : `ContextLWJGLAWT` (826 lignes) se coupe en `window.awt.AwtWindow` (JFrame, écouteurs, `TypedCharacters`,
  boucle `invokeLater`) et `render.gl.GlAwtSurface` (l'`AWTGLCanvas`, `GLData` MSAA 4 et vsync coupée,
  `ContextLWJGLAWT.java:191-193`, `paintGL` → `runFrame`). Le canvas dépend de l'API (`AWTGLCanvas`, `AWTVKCanvas`) :
  la fenêtre AWT le demande au backend de rendu (`AwtSurfaceFactory`, service du backend), sans dépendre de lui.
- **SDL3** (S1) : la fenêtre est créée avec `SDL_WINDOW_OPENGL` ou `SDL_WINDOW_VULKAN` ; GL reçoit ses pointeurs de
  fonction par `getProcAddress` (LWJGL accepte un `FunctionProvider`), Vulkan sa surface par `createSurface`.
- **`GaleContext`** garde le cycle de vie de l'application, les files d'événements, le thread périodique, le
  `ResourceManager` et la frame ; il possède une `WindowBackend` et un `RenderDevice` au lieu d'en hériter.
- **Null** (`render.nil.NullDevice`) : accepte tout ce que la validation accepte, ne dessine rien, relit du noir,
  compte les appels et les destructions (pour les tests). Avec `window.headless.HeadlessWindow` (aucune fenêtre, frames
  à la demande du test), une application gale tourne dans `mvn test` ; `GaleContextTest` en devient un cas particulier.

## 7. Conventions

| Sujet | Aujourd'hui | Avec l'API | Qui change |
|---|---|---|---|
| profondeur NDC | [-1, 1] (`Matrix4f.java:105-131`, `:142`) | **[0, 1] pour les dessins de l'API**, [-1, 1] pour ceux de la façade, même dans une passe de l'API (`glClipControl` dans l'état appliqué au dessin, §4) | etk : `createMatrixPerspectiveZO`, `createMatrixOrthoZO` ; chaque appelant à sa migration |
| picking d'ege | rayon de `z = -1` à `z = 1` (`ProjectionPerspective.java:45-46`) | `z = 0` à `1` pour une projection ZO | ege, avec sa caméra |
| frustum CPU | plan proche `w + z` (`dementia/…/Frustum.java:30-37`) | `z` seul en ZO ; l'ancien reste juste (plus large) | dementia, optionnel |
| cascades | `ShadowCascade.java:203-204` suppose [-1, 1] | ortho ZO | ege, avec la passe d'ombres |
| Y des rectangles | bas-gauche | bas-gauche dans l'API | rien ; Vulkan convertit |
| Y en Vulkan | — | fenêtre retournée (hauteur négative) ; cibles hors écran **non retournées** : même disposition mémoire qu'en GL, donc les coordonnées de texture des passes plein écran (`v_texCoord * 2.0 - 1.0`) restent justes | backend ; face avant inversée hors écran (état dynamique) |
| origine des textures | ligne 0 = première ligne envoyée | idem en GL et en Vulkan | rien |
| relecture | `glReadPixels` bas → haut, retourné par `FrameCapture` | `PixelData` toujours haut → bas | `FrameCapture` |
| `gl_FragCoord` | origine bas-gauche | GL inchangé ; Vulkan : haut-gauche dans la passe fenêtre | bruit de `fogComposite` (différence tolérée en GL contre Vulkan) |

**Pourquoi la profondeur peut basculer par dessin.** Avec `glDepthRange(0, 1)`, la profondeur fenêtre est
`(z_ndc + 1) / 2` en [-1, 1] ; une projection ZO vaut la projection GL prémultipliée par `z' = (z + w) / 2`, donc
`z_ndc' = (z_ndc + 1) / 2` : **la même profondeur fenêtre**, `f/(f-n) + fn/((f-n) z)` dans les deux cas, au dernier
bit de flottant près. Un tampon de profondeur, une carte d'ombre ou un polygon offset se partagent donc entre une
passe [-1, 1] et une passe [0, 1] ; chaque shader reste cohérent avec les matrices qu'on lui donne. Plus de commit
« big bang » (gale + etk + ege + eMapRender + dementia d'un coup) : chaque appelant bascule en migrant (question Q3).

**Les images de référence.** GL par l'API contre GL par la façade : **0 px exigé**. Un shader hérité garde son texte ;
un shader natif passe par `glslc -O0` et SPIRV-Cross, qui gardent l'arithmétique ; une projection ZO ne change que
les derniers bits de la profondeur, ce qui peut retourner un pixel en égalité de profondeur (les décalques ont leur
polygon offset). Attendu : 0 px ; un écart est regardé, expliqué, et les images réenregistrées dans le commit qui le
cause, comme pour `menu` en R1. GL contre Vulkan (R6) : une tolérance par scène, fixée sur mesure (MSAA de llvmpipe
contre lavapipe, mips, D32F au lieu de D24, `gl_FragCoord`).

## 8. Découpage

Chaque lot est un commit (ou deux) qui garde le build vert et les 5 scènes de référence ; « scènes » = la commande
`compare` complète ; « vérif API » = `gale/tools/render-api-check.sh` à 0 px.

| Lot | Contenu | Testé par |
|---|---|---|
| **R2.1** types et backend null (gale) | paquet `render` : énumérations, records, interfaces, `UniformData` (std140), modèle de réflexion, validation commune ; `render.nil.NullDevice` | tests unitaires : clés de pipeline, offsets std140 (vec3, struct `Light[8]`, `mat4` en colonnes), erreurs de validation sur `NullDevice` ; scènes inchangées |
| **R2.2** chaîne de shaders (début de R3) | `ShaderBuild` (glslc, spirv-cross, réflexion, `glSlot`, GLSL GL), includes déplacés d'ege, lint des shaders hérités, `gale:view_scene.glsl` ; ege délègue `ShaderAssembler` | tests du lecteur de réflexion sur des JSON de référence (sans outil dans `mvn test`) ; build de gale avec l'outil ; `ShaderAssemblerTest` d'ege. **Fait (2026-12-03)**, détails en §5.2 |
| **R2.3** backend GL : objets | `GlDevice` : buffers DSA, textures (cube, mips), samplers, programmes natifs et hérités, VAO par disposition, pipelines ; `GlState` devient `GlStateCache` du périphérique, la façade passe par lui | `GlStateTest` étendu ; scènes à 0 px (le suivi a déménagé). **Fait (2026-12-03)**, détails ci-dessous |
| **R2.4** backend GL : frames et commandes | `Frame` et `beginFrame` (2 frames en vol, anneau persistant + fences), encodeurs, cache de FBO, load/store/résolution, effacement de rectangle, états dynamiques, `glClipControl` et samplers dans l'état appliqué, restauration à la fermeture, relecture, `GlInterop` ; appli `test/apicheck` (qui pilote ses frames elle-même) + `tools/render-api-check.sh` | allocateur d'anneau (pur) ; vérif API : la grille par la façade = par l'API, dont un dessin de façade dans une passe de l'API ; scènes. **Fait (2026-12-03)**, détails ci-dessous |
| **R2.5** la frame dans gale, destruction différée | `GaleContext` passe par `beginFrame`/`close`, `destroyLater`, `ResourceManager.cleanUp` par lui, `FrameCapture` par `captureWindow` | `ResourceLifecycleTest` sur `NullDevice` (détruit après 2 frames, `release()` d'un autre thread) ; scènes. **Fait (2026-12-03)**, détails ci-dessous |
| **R2.6** ressources sur l'API (3 commits : textures, buffers/VAO, programmes) | `ResourceTexture2`/`File`/`CubeMap` → `GpuTexture` (RGB → RGBA8) ; `ResourceVirtualArrayObject`/`BufferObject`, `VertexArray` → `GpuBuffer` + `VertexLayout` ; `ResourceProgram` → `ShaderProgram` hérité ; `getRendererId()` & co `@Deprecated` par `GlInterop` | scènes à 0 px après chaque commit ; tests de cycle de vie. **Fait (2026-12-03)**, détails ci-dessous |
| **R2.7** fenêtre séparée | `WindowBackend`, `RenderBackendProvider`, `ServiceLoader`, `AwtWindow` + `GlAwtSurface`, `HeadlessWindow`, `Gale.run` par la fabrique, `-Dgale.backend`, `-Dgale.window` | test sans écran (null + headless, 3 frames de l'appli `apicheck` en mode API) ; scènes ; eMapFactory démarré à la main. **Fait (2026-12-03)**, détails ci-dessous |
| **R2.8** façade amincie | `OpenGL` `@Deprecated`, branchée sur `GlDevice`, lève sous Vulkan, ne fait rien sous null, refuse un changement de framebuffer dans une passe ; cliquets `OpenGL.` et `GlInterop.` dans les 7 modules (ewol : après sa refonte) | cliquets ; `FacadeModeTest`, `HeadlessFacadeTest` (une appli sur la façade, null + headless) ; scènes. **Fait (2026-12-03)**, détails ci-dessous |
| **R2.9** premier appelant réel (dementia) | `SkyRenderer` (143 lignes) : `sky.vert/frag` natifs, set 0 de 12 uniforms, `GlInterop.currentTarget()` | `village_day` et `night_fog` à 0 px, plus les 3 autres. **Fait (2026-12-03)**, détails ci-dessous (écart : bloc `Draw` du set 2, pas de set 0) |
| **R2.10** doc | `API.md`, `RESOURCES.md`, `RUNTIME.md`, note « fait » dans `RENDER_BACKENDS.md` | relecture. **Fait (2026-12-03)**, détails ci-dessous : **R2 est fini** |

**R2.1, faits (2026-12-02).** Les paquets `render` et `render.nil` existent ; ce que la conception laissait ouvert, tranché au plus simple :

- types ajoutés pour que les signatures compilent : `Filter`, `MipFilter`, `Wrap`, `BorderColor`, `CullMode`, `FrontFace`, `PolygonMode`,
  `BlendFactor`, `BlendOp`, `CompareFunc` (copies sans LWJGL de celles de `backend3d`), `ColorMask` (record), `RenderTargetDesc` ;
- `render.PixelRect` est un **nouveau** record : celui de `backend3d` reste, le déplacer touche dementia (R2.8) ;
- écarts d'interface : `Pipeline extends GpuObject` (détruit avec son programme), `ResourceSet.bindings()` (la validation lit les
  textures liées), `RenderDevice.close()` sans exception contrôlée, `ShaderProgram.uniform` a une implémentation par défaut ;
  `isDestroyed()` est vrai **dès** `destroyLater` (l'objet est inutilisable ; la mémoire part `framesInFlight` frames plus tard) ;
- réflexion : `arrayLength` 0 = pas un tableau ; `UniformRef.ABSENT` a `set = -2` ; `UniformRef` porte `arrayStride` et
  `matrixStride` (révisé après relecture : la foulée std140 déduite du type est fausse pour des push constants std430) ; le
  constructeur à cinq arguments donne les foulées std140 du type ; une structure ne s'écrit que membre par membre
  (`in_lights[3].color`), un tableau de `mat4` entier par `setMatrices` ;
- `BlockLayout.builder` calcule le std140 (tests, programmes hérités) ou, avec `Packing.STD430`, le std430 : une structure std140
  est arrondie à 16 o, une structure std430 à son alignement le plus grand, un bloc non ;
- validation commune : `RenderRules` (descriptions, uploads), `FrameRules` + `PassRules` (une instance par frame / par passe, que
  chaque backend appelle avant d'exécuter), `UploadTracker` (une écriture par frame, jamais après un dessin), `RingBlockCache`
  (réutilisation par `version()`), `RenderThreadGuard` ; 8 attachements couleur au plus ; les frames sont numérotées à partir de 1 ;
- règles d'usage choisies : `upload` de texture et `copy*`/`blit` exigent `TRANSFER_DST`/`TRANSFER_SRC`, `upload` de buffer exige
  `DYNAMIC` ; une texture multi-échantillon est un attachement seul (ni `SAMPLED` ni `TRANSFER_DST`) ; un cube a 6 couches ;
  `CompareFunc`-sampler sur un binding non `shadow` est refusé (et inversement) ; un jeu de push constants doit égaler la
  disposition du programme du pipeline courant ;
- `NullDevice` : fenêtre 800×600 mono-échantillon (`setWindowSize`), anneaux de 1 Mo par frame et par type, `registerProgram` /
  `createProgram` pour donner une réflexion à un programme, compteurs (`drawCalls`, `passCount`, `liveObjectCount`,
  `destroyedObjectCount`, `pendingDestroyCount`, `isReleased`) ; le thread de rendu est celui qui l'a construit (`bindRenderThread`).

**Décisions pour R2.2, R2.4 et R6** (relecture de R2.1, 2026-12-02 ; rien n'est codé dans R2.1, ce sont des contraintes
pour les lots suivants) :

- **R6 (Vulkan)** : tous les bindings déclarent `ALL_GRAPHICS` comme étages et toute disposition de pipeline déclare **une
  plage de push constants de `maxPushConstantBytes`**, pour que les dispositions restent compatibles d'un programme à
  l'autre (un set ou des push constants lus par un seul étage rendraient deux dispositions incompatibles et perturberaient
  leurs sets). Un programme **sans set 0** (ewol) reçoit un set 0 vide dans sa disposition ; passer d'ewol à un programme 3D
  perturbe le set 1 (les sets 0 et 2 survivent), et le backend le re-lie au prochain dessin.
- **R2.2 (chaîne de shaders)** : le lecteur de réflexion **normalise la taille d'une structure** (spirv-cross rapporte la
  taille déclarée, sans arrondi : `Light` fait 72 et non 80) pour que les `BlockLayout` réfléchis et ceux faits à la main
  (`BlockLayout.builder`) soient `equals`, car la validation les compare ; `SetLayout` refuse un `RING_BLOCK` à un binding
  autre que 0 (un seul offset dynamique par set).
- **R2.4 (backend GL, frames et commandes)** : refuser une passe qui mêle des vues de la fenêtre et des textures hors écran ;
  refuser un viewport de largeur ou de hauteur 0 ; `generateMipmaps` exige `TRANSFER_SRC | TRANSFER_DST` ; capacités pour
  `depthBiasClamp` et l'anisotropie ; un anneau épuisé grandit (ou politique claire : erreur nommée, pas de coupe
  silencieuse) ; internaliser les dispositions, ou mettre en cache par pipeline la compatibilité vérifiée au dessin, pour
  ne pas comparer des `record` profonds (`equals` de `SetLayout`) à chaque dessin.

**R2.3, faits (2026-12-03).** Paquet `org.atriasoft.gale.render.gl` (le seul de `render` à toucher LWJGL ; le cliquet `RenderApiLwjglRatchetTest` l'exclut) :
`GlDevice` (objets, file de destruction), `GlStateCache`, `GlPipelineState`, `GlFormats` (tables, pures), `GlWriter` (les appels GL derrière le cache),
`GlProgram` + `LegacyReflection` + `BlockLeaves` + `UniformBlockWriter`, `GlVertexArrays` + `VaoKey`, `GlBuffer`/`GlTexture`/`GlSampler`/`GlPipeline`/`GlResourceSet`.
Vérifié sur un vrai contexte (Xvfb + llvmpipe, GL 4.6 compat) par `tools/gl-device-check.sh` (`GlDeviceSmoke`, dans `src/test`) : un objet de chaque sorte, le
programme natif `sample/litShadow`, un programme hérité (`simple3D`), les push constants écrites puis relues par `glGetUniform`, un pipeline appliqué par le cache.

- **Le suivi d'état partagé** : `GlState` reste dans `backend3d` (API publique, ege le nomme) ; `GlStateCache` (render.gl) en possède l'instance vivante (`GlStateCache.shared()`,
  celle de `OpenGL` ; un `GlDevice` prend le même par défaut) plus les **drapeaux appliqués** (`StateFlag`, la même table que `OpenGL.FLAGS_STATES`) et ce que seule l'API
  touche : face culling et sens, largeur de ligne, masque couleur, équations de blend, `glClipControl`, VAO, sampler par unité, plage par point de bloc, alignements de pixels.
  Écarts avec la conception : les setters de `GlState` sont publics (le backend écrit à travers) ; le **programme en cours est vivant dans `GlState`** (plus de `OpenGL.programId`
  synchronisé à la capture) ; `GlState` garde les facteurs de blend **alpha** à part (un `glBlendFunc` les pose tous, seul un pipeline les sépare, la restauration appelle alors
  `glBlendFuncSeparate`) ; la façade dit au cache ses `glColorMask`, `glLineWidth`, `glPixelStorei`, `glBindVertexArray` (`OpenGL.bindVertexArray`). Un état que le cache n'a jamais
  vu poser est *inconnu* (`forgetApiState()` à la création du périphérique) : le premier dessin de l'API l'écrit. Le diff est pur (`GlStateCache.Writer` reçoit ce qui doit être écrit).
- **Pipeline** : `GlPipelineState.of(programme, PipelineState)` traduit une fois (primitive, culling, sens, mode, offset, ligne, profondeur, blend séparé, masque) ;
  `GlStateCache.apply` écrit la différence. Le **clamp** du depth bias est ignoré (`glPolygonOffsetClamp` est une extension) ; l'offset s'active par le drapeau du mode de polygone.
  Viewport, scissor, couleur de blend restent dynamiques (R2.4).
- **Textures** : renderbuffer si l'attachement n'est ni `SAMPLED` ni `TRANSFER_DST` (tout MSAA) ; sinon objet texture en stockage immuable (`glTextureStorage2D/3D`, `levelCount()`
  niveaux) avec des paramètres de repli (LINEAR, CLAMP_TO_EDGE) pour qu'une texture soit complète sans sampler ; `BGRA8` est stocké RGBA8 et envoyé en `GL_BGRA` ; `DEPTH24`
  est toujours annoncé (GL 4.5 l'a, c'est Vulkan qui choisira D32F) ; `GlFormats.widenRgbToRgba` fait le RGB8 → RGBA8 de l'appelant. Un segment non natif est copié
  avant l'envoi (un segment natif part tel quel). Capacités : `depthResolves = {ANY}` (tout ce que promet un blit GL), push 128 o, `maxSamplersPerStage = min(16, GL)`,
  le périphérique exige 32 unités de texture combinées (le schéma de slots en prend 32).
- **Programmes natifs** : `X.vert.spv` présent → natif (les deux étages, sinon `RenderException`). La réflexion vient de `ProgramLinker.link` sur les `.refl.json`, le GLSL de
  `X.gl`. **Garde-fou** : le `sourceHash` du `.refl.json` est comparé à celui du source assemblé aujourd'hui (`ShaderBuild.sourceHash`, seul changement fait dans `render.shader`,
  quatre lignes) : une sortie de build périmée (`target/classes` d'avant une modification de shader ou d'include) lève une `RenderException` qui dit de relancer le build. Un shader
  `#version 450` sans sorties est refusé de la même façon. Les `UniformData` des push constants sont écrites **par membre** (`BlockLeaves` : `gale_push.in_colors`,
  `gale_push.in_weights[0]`, une feuille par membre de chaque élément d'un tableau de structures) par `glProgramUniform*v`, **seulement ce qui a changé *pour ce programme***
  (`UniformBlockWriter` garde une copie des octets envoyés à chaque programme : GL range les uniforms par programme, les push constants de Vulkan survivent au changement de
  pipeline, donc un programme repris plus tard reçoit ce qu'il a manqué).
- **Programmes hérités** : source assemblée par `ShaderIncludes.assemble` (le fichier tel quel s'il n'a pas d'`#include`), compilé comme `ResourceProgram` (liaison par nom de
  `in_position` 0, `in_extureCoords` 1, `in_normal` 2, `in_colors` 3, édition de liens, validation). Réflexion par introspection (`LegacyReflection`, pure) : uniforms libres =
  bloc `Draw` du set 2 (disposition std140 *descriptive* : les valeurs partent par `glProgramUniform*`, comme les push constants), samplers = set 1 dans l'ordre d'OpenGL (un
  tableau prend `n` bindings), leurs unités posées une fois au chargement (`16 + binding`), attributs = entrées. Types sans équivalent (`sampler3D`, doubles) : ignorés. Une
  structure dans une structure : refusée.
- **VAO** : `VaoKey` = (disposition, tampon et offset par binding, tampon d'index) ; `GlVertexArrays` en fait un par clé, en DSA (rien n'est lié à la création), supprime ceux
  d'un tampon détruit, plafonne à 2048. Les index 8 bits ne sont pas gérés ici (convertis au chargement, §2.4).
- **Fils et destruction** : tout sur le fil de rendu (celui qui construit le périphérique), sauf `capabilities()` et `destroyLater`. La file de destruction est là
  (`destroyLater` marque, un pipeline part avec son programme) mais **vide sans frames** : `collectRetired(frame)` et `frameEnded()` (visibilité paquet) sont à appeler par
  `beginFrame`/`close` de la frame (R2.4) ; `beginFrame()` lève `UnsupportedOperationException` en attendant.

**Ce que R2.4 doit savoir** : (1) la façade doit appeler `GlStateCache.restoreForFacade(GlWriter.INSTANCE)` avant ses dessins quand `isApiTouched()` (clip control [-1, 1], culling GL par défaut,
équations ADD, masque couleur, plus aucun sampler là où l'API en a posé) : le crochet n'est pas câblé, aucun dessin de l'API n'existe encore ; le crochet des drapeaux appliqués l'est
(`OpenGL.updateAllFlags` consulte `takeFlagsDirty()`). (2) Les dessins de l'API passent par `cache.apply(pipeline.glState(), GlWriter.INSTANCE)`, `bindVertexArray`, `bindSampler`,
`bindUniformRange`, `clipControl(true, …)` du cache, jamais par un appel GL direct. (3) Ordre au dessin : programme (donc `apply`), puis `writePushConstants`/`writeDrawUniforms` du
programme *courant* à chaque dessin (leur mémoire est par programme). (4) `GlDevice.vertexArray(...)` rend le VAO d'une disposition et de ses tampons (le lier par le cache).
(5) Un `GlDevice` doit être construit sur le fil GL, contexte courant (`GL.createCapabilities()` fait), et refuse GL < 4.5.

**R2.4, faits (2026-12-03).** Frames, encodeurs, passes et `GlInterop` dans `render.gl` ; vérifiés par `tools/render-api-check.sh` (ci-dessous)
et `tools/gl-device-check.sh` (une vérification par sujet, dont `GlInterop`).

- **Frames** : `beginFrame` attend la fence de la frame `n - 2` (`FrameFences`, pure : pas de 1 s, `DeviceLostException` après 10 s), avance
  `lastBegun`, supprime ce qui a été retiré deux frames plus tôt et ouvre la région de la frame dans l'anneau ; `GlFrame.close` sert les captures
  (`readWindow`, framebuffer 0, lignes du haut en bas), rend l'état à la façade, puis pose la fence (`frameEnded`). La fenêtre (taille lue dans
  `GL_VIEWPORT` à la construction, échantillons, format de profondeur) change par `setWindowSize`, refusé frame ouverte ; sous GL, `setWindowSize` écrit aussi le viewport et la boîte de scissor (comme la façade, suivi d'état compris) quand ils couvraient toute l'ancienne fenêtre (OpenGL ne les change pas au redimensionnement, et une vue de l'API en prend le rectangle dans le suivi : §8.11 de RENDER_R4.md) ; un viewport choisi par l'application reste.
- **Anneau** (`GlRing` + `RingAllocator`, pur) : un buffer persistant cohérent (`MAP_WRITE | PERSISTENT | COHERENT`), une région de 4 Mo par
  frame en vol, allocation à pointeur alignée (16 o pour sommets et index, `uniformOffsetAlignment` pour les blocs). **Épuisement** : la région
  double (par 4 Ko) jusqu'à 256 Mo, l'ancien buffer est retiré (supprimé deux frames plus tard) ; au-delà, `RenderException` « exhausted », jamais
  de coupe silencieuse. La mémoire mappée vit dans une `Arena.ofShared()` fermée à la suppression : une tranche périmée lève au lieu d'écrire
  dans un buffer mort.
- **Passes** (`GlRenderPass`) : framebuffers en cache par attachements (`FramebufferKey` : nom, renderbuffer, couche, niveau ; `GlFramebuffers`,
  retirés quand un attachement part) ; `CLEAR` par `glClearNamedFramebuffer*` sur la zone, `DONT_CARE` par `glInvalidateNamedFramebufferSubData` ;
  à la fin, résolution MSAA couleur et profondeur par blit `NEAREST` de la zone, puis invalidation des `StoreOp.DONT_CARE`. Viewport, scissor (test
  actif dans toute passe) et constante de blend sont dynamiques, posés par différence ; `clearColor`/`clearDepth` d'un rectangle. Un dessin :
  `cache.apply(pipeline)`, `clipControl(true)`, sets (bloc d'anneau par `RingBlockCache` puis `bindUniformRange`, bloc statique, textures et
  samplers sur `16 × set + binding`), set 2 hérité et push constants par `glProgramUniform*` du programme courant.
- **Encodeur** : copies (`glCopyNamedBufferSubData`, `glCopyImageSubData`), blit, mipmaps, relecture (prête à l'appel en GL : `glGetTextureSubImage`,
  ou `glReadPixels` d'un renderbuffer par son framebuffer ; lignes du haut en bas), groupes de debug.
- **Rendre l'état à la façade** — écart avec §4, *instantané à la première écriture* et non à `beginPass` : la première écriture de l'API après la
  façade copie son suivi, ses drapeaux appliqués, ses cubes, son masque couleur, sa largeur de ligne, ses alignements de pixels et son état de
  stencil (`GlStateCache.touch`) ; chaque dessin de l'API **force** ce que les pipelines ne modélisent pas : drapeaux stencil, sRGB du framebuffer,
  alpha-to-coverage, couverture d'échantillons, depth clamp, primitive restart (les deux), opération logique et distances de clip à faux, stencil
  `ALWAYS`/`KEEP`/masque d'écriture plein. `restoreForFacade` remet clip [-1, 1], culling `BACK`/`CCW`, équations `ADD`, samplers 0, VAO 0, clamp 0, masque,
  ligne, alignements (4 par défaut), stencil, cubes, puis le diff du suivi (profondeur, mode et offset de polygone, facteurs de blend, textures 2D,
  unité active) et les drapeaux appliqués. Les clears de profondeur de l'API n'écrivent que la profondeur (`glClearNamedFramebufferfv`), même sur
  `DEPTH24_STENCIL8` : l'API n'a pas de clear de stencil. Appelé par
  `OpenGL.handBack()` au début des 35 entrées de la façade qui écrivent ou dessinent (un booléen quand l'API n'a rien écrit : rien ne change pour
  un appelant qui ne l'utilise pas), à la fermeture d'une passe (après avoir remis framebuffers, viewport, scissor et programme d'avant la passe)
  et d'une frame. L'instantané est exact : la façade ne peut rien changer entre lui et la restauration sans passer par `handBack`.
- **Autres écarts** : un VAO **par disposition** (`GlVertexInput`, tampons liés dedans par différence) au lieu de `VaoKey`, dont la clé changeait à
  chaque dessin avec l'offset de l'anneau, plafonné à 2048 dispositions (`RenderException` au-delà, sans éviction) ; `forgetApiState()` ne compte plus comme écriture de l'API ; les textures cube et tableau de l'API sont
  suivies par le cache, les 2D par le suivi de la façade ; une texture de la fenêtre ou d'un `GlInterop.Target` porte son framebuffer (une passe le
  lie tel quel, et refuse de le mêler à des textures du périphérique) ; le clamp du depth bias est une capacité (`depthBiasClamp` : GL 4.6 ou
  `ARB_polygon_offset_clamp`, `glPolygonOffsetClamp`), l'anisotropie aussi (`maxAnisotropy`, 16 au plus) ; la compatibilité des sets est mémorisée
  par pipeline dans `PassRules` plutôt que d'internaliser les dispositions.
- **`GlInterop`** : `glName(texture)` et `glName(texture, sampler)` (la texture reçoit les paramètres du sampler), `glName(buffer)`,
  `wrap(device, name, desc)` (la façade la supprime ; le périphérique n'en lâche que ses framebuffers, à `destroyLater` et dès que la façade supprime le nom, le nom pouvant être réutilisé par GL), `currentTarget(device)`.
- **Vérif API** : `RenderApiCheck` (`src/test/.../test/apicheck`, shaders hérités dans `data/apicheck`) dessine 10 cellules de 64 px par la façade
  puis par l'API, et exige 0 px d'écart : anneau et index avec sommet de base, blend constant, depth bias, fil de fer, scissor et effacement d'un
  rectangle, résolution MSAA couleur et profondeur, passe de profondeur seule lue en `sampler2DShadow`, dessin de façade dans une passe de l'API,
  `sample/litShadow` natif (textures 2D, cube, tableau, 12 ombres), relecture. La façade redessine sa grille après deux frames de l'API avec des
  états posés une seule fois, et l'API laisse exprès d'autres valeurs (fonction et masque de profondeur, offset, ligne) : un état non rendu se
  voit. Deux mutations (diff du suivi non rendu, `handBack` vide) la font échouer. La moitié façade est propre à GL : sous Vulkan (R6), comparer
  la moitié API au `api.rgba` d'un passage GL.

**Ce que R2.5 doit savoir** : (1) `GaleContext` ouvre `device.beginFrame()` et la ferme après tous les dessins de la frame, façade comprise (la
fermeture rend l'état et pose la fence) ; `setWindowSize` avant `beginFrame` quand la fenêtre change. (2) La destruction différée n'avance qu'avec
les frames. (3) `captureWindow` donne des lignes du haut en bas, alors que `FrameCapture.toImage` attend celles de `glReadPixels` : convertir.
(4) Le périphérique doit utiliser `GlStateCache.shared()` (le défaut de `new GlDevice()`), celui de la façade. (5) Une frame fermée par une
exception rend quand même l'état ; une passe restée ouverte est refermée par la frame.

**R2.5, faits (2026-12-03).** Vérifiés par `ResourceLifecycleTest`, `GaleContextDeviceTest`, `NullDeviceLifecycleTest` (`NullDevice`),
`tools/gl-device-check.sh`, `tools/render-api-check.sh` et les 5 scènes à 0 px.

- **Le périphérique** : `ContextLWJGLAWT.initGL` fait un `GlDevice` (cache `GlStateCache.shared()`) sur l'EDT, contexte courant, et le donne à
  `GaleContext.setRenderDevice`, qui le passe au `ResourceManager`. Un contexte < 4.5 n'en a pas (journalisé) : la façade dessine seule, les
  ressources se nettoient comme avant. Accesseurs `getRenderDevice()` et `getFrame()` (écart : `getFrame()`, le style de `GaleContext`, et non `frame()`).
- **La frame** (`GaleContext.drawWithContext`) n'existe que si gale dessine (`needRedraw`) : une frame sautée n'ouvre rien, la destruction différée
  attend le dessin suivant (un éditeur au repos garde jusque-là ce qu'il a libéré). Ordre : `setWindowSize` si la taille a changé (écart : ajouté à
  `RenderDevice`, GL et null l'avaient), `beginFrame` sous le verrou des messages, `updateContext`, `onDraw`, `OpenGL.flush`, la capture, `close()`
  (try-with-resources : une exception de `onDraw` ferme la frame), puis `swapBuffers`. `onRegenerateDisplay` et les `updateContext` d'après le dessin
  restent hors frame. L'anneau du `GlDevice` naît au premier `transient*` et non au premier `beginFrame` : une frame de la façade seule coûte une fence.
- **Destruction des ressources** — écart avec §2.10 : elles tiennent encore des noms GL, pas des `GpuObject` (R2.6). `RenderDevice.deferDestruction(Runnable)`
  (tout fil ; `DeferredDeletions`, commun aux backends) exécute un travail sur le fil de rendu quand la frame `index + framesInFlight` commence,
  comme `destroyLater` ; `close()` sur le fil de rendu exécute ce qui reste, ailleurs l'oublie ; refusé après `close()` ou `abandon()` (retourne `false`, le gestionnaire reprend alors le chemin sans périphérique :
  `resourceListToDestroy`, nettoyé à l'`updateContext` suivant). `RenderDevice.abandon()` : contexte perdu, aucun appel GL quel que soit le fil (un nouveau contexte peut être courant),
  les objets sont marqués détruits, la file est oubliée, l'écouteur de `GlStateCache` retiré. Un périphérique remplacé (`setRenderDevice(D2)`) laisse ses fermetures dans sa file :
  `destroyRetired` ne fait rien si le gestionnaire tient un autre périphérique que celui où la fermeture fut posée (la file du remplaçant en est propriétaire), donc `D1.close()` après la bascule ne saute pas les deux frames de D2. `DeferredDeletions.runDue` ne lance une entrée que s'il la retire lui-même (`remove` par identité) : un `clear()` d'un autre fil (fermeture hors fil de rendu) ne la fait ni lancer deux fois ni en prendre une autre. `ResourceManager.release` à 0 :
  la ressource quitte la liste tout de suite, entre dans `retired` et passe à `deferDestruction` ; `cleanUp()` tourne donc sur le fil de rendu deux
  frames plus tard, quel que soit le fil qui libère (aujourd'hui l'EDT dans et hors `paintGL`, le fil périodique, les chargeurs). Qui la sort de
  `retired` la nettoie, une fois : le périphérique, `updateContext` une fois le périphérique détaché, `contextHasBeenDestroyed` (après
  `removeContextToLate`), ou un nouveau périphérique (`setRenderDevice` lui repasse l'attente). Une cascade (un programme rend ses shaders) attend
  ses propres frames. Sans périphérique, rien ne change (`resourceListToDestroy`, `runOnGlThread`). Aucun verrou par dessin : `release` appelle le
  périphérique hors du verrou du gestionnaire, `deferDestruction` prend `lifecycleLock` comme `destroyLater`, `beginFrame` vide la file sans verrou.
- **Capture** : `FrameCapture.processPending(Frame)` par `captureWindow`, convertie par `toImage(PixelData)` (haut en bas) ; sans périphérique,
  la lecture de la façade ; rien tant que la fenêtre n'a pas de taille, comme avant.
- **Fermeture** : `operatingSystemShutdown` détache le périphérique après `onDestroy`, les deux `updateContext` nettoient ce qui attendait ses
  frames, puis `close()` sur le fil de rendu, contexte courant ; sans contexte il est abandonné (`abandon()`, aucun appel GL, écouteur retiré).
  `operatingSystemOpenGlContextDestroy` le détache et l'abandonne (`abandon()`) ; `ContextLWJGLAWT.makeRenderDevice` l'appelle quand un périphérique existe déjà : lwjgl3-awt détruit le contexte du canvas quand il est retiré de la fenêtre et rappelle `initGL` à l'ajout suivant.

**Ce que R2.6 doit savoir** : (1) avec des `GpuObject`, `cleanUp()` pourra appeler `destroyLater` de n'importe quel fil et `release` nettoyer
tout de suite ; mais `cleanUp()` tourne aujourd'hui sur le fil de rendu (plusieurs sont `synchronized`, ou lisent des champs du fil de rendu) :
le sortir de ce fil est un changement de contrat à vérifier ressource par ressource. Les ressources d'ewol, ege, eMapRender, loader3d gardent
leurs noms GL jusqu'à R4 : `deferDestruction` reste leur chemin. (2) Sans périphérique (GL < 4.5), les ressources sur l'API ne pourront plus
exister : refuser au démarrage, ou garder un chemin. (3) Un `GlDevice` dont le contexte est perdu est abandonné par `abandon()` (écouteur de `GlStateCache.shared()` retiré, aucun appel GL) :
un backend qui recrée son contexte (R2.7) passe par `operatingSystemOpenGlContextDestroy()` avant de faire le nouveau périphérique. (4) `beginFrame` (l'attente de la fence de n − 2 et les
nettoyages) tourne sous le verrou des messages, comme `updateContext` avant lui ; `DeviceLostException` (fence > 10 s) sort de
`operatingSystemDraw` et arrête l'application, sans reprise. (5) Le chemin de dessin de `GaleContext` appelle encore la façade (GL) : un test sans
écran passe un `NullDevice` à `GaleContextTest.setRenderDevice` (ou au `ResourceManager`) et tourne les frames lui-même, jusqu'à R2.7/R2.8.

**R2.6, faits (2026-12-03).** Trois commits (textures, buffers et vertex arrays, programmes), chacun suivi des 5 scènes à 0 px ;
vérifiés par `ResourceDeviceObjectsTest` (`NullDevice`), `ResourceLifecycleTest`, `VertexArrayLayoutTest`, `GlLabelTest`,
`tools/gl-device-check.sh` (vertex array et programme de la façade) et `tools/render-api-check.sh`.

- **Le périphérique est requis** (point (2) de R2.5, tranché) : sans lui (contexte < 4.5, ou moins de 32 unités de texture),
  `ContextLWJGLAWT.makeRenderDevice` journalise la vraie raison (celle du `RenderException` de `GlDevice`) avec la version et le moteur GL
  détectés, et arrête l'application (`stop(1)`) ; `stop` n'agit qu'à la boucle suivante, donc `paintGL` ne dessine plus rien d'ici là (pas
  d'appel à l'application, qui a besoin du périphérique). Il n'y a plus de chemin sans périphérique pour les ressources migrées. llvmpipe
  donne 4.6 : rien ne change pour les tests. La demande de profil de `GLData` ne change pas (compatibilité, version par défaut) : un pilote dont
  le profil de compatibilité est en dessous de 4.5 est refusé, et macOS (GL 4.1 au plus) est servi par le backend Vulkan (R6, MoltenVK), pas
  par GL. Tant qu'il n'y en a pas (tests unitaires, fermeture), une ressource attend : `updateContext` rend `false`.
- **Point d'entrée** : `resource.DeviceObjects` (privé au paquet), le périphérique de `ResourceManager.getRenderDevice()`. Sur `GlDevice`
  la façade nomme les objets par `GlInterop` ; sur un autre backend (le null des tests) les mêmes objets sont faits, rien n'est demandé à
  la façade. Les ressources ne touchent pas le cache : créations en DSA, puis l'état que l'ancien code laissait (texture liée à l'unité 0,
  VAO 0, `GL_ARRAY_BUFFER` 0), remis par la façade.
- **Textures** : `ResourceTexture2` (donc `ResourceTextureFile`) et `ResourceTextureCubeMap` tiennent une `GpuTexture` RGBA8 sans mip
  (une image RGB est élargie) ; même taille, même texture renvoyée ; autre taille ou autre périphérique, une nouvelle et l'ancienne par
  `destroyLater`. Filtre et wrap sont posés sur la texture par `GlInterop.glName(texture, sampler)` (la façade n'a pas de sampler).
  Écart avec la règle d'upload de §2 : `GlInterop.uploadForFacade` envoie sans la vérifier (une ressource de la façade change sa texture
  quand elle veut, plusieurs fois par frame : les polices d'ewol) et remet `GL_UNPACK_ALIGNMENT` à la main, hors cache.
- **Buffers** : `ResourceVirtualArrayObject` (`VertexLayout.SEPARATE_STREAMS`), `ResourceVirtualBufferObject` et `VertexArray` font un
  buffer `STATIC` de la taille des données au premier envoi ; un buffer qu'on envoie de nouveau (deuxième envoi, tableau dynamique,
  `Usage.streamDraw`/`dynamicDraw` de `VertexArray`) devient un buffer `DYNAMIC` avec de la marge (puissance de deux suivante, 64 octets
  au moins) que les envois qui y tiennent réécrivent sur place (`glNamedBufferSubData`, `GlInterop.uploadBufferForFacade` : sans la règle
  d'un envoi par frame, comme `uploadForFacade` pour les textures ; le pilote garde ce qu'un dessin déjà soumis lit), et seul un envoi
  qui ne tient plus fait un buffer neuf, l'ancien par `destroyLater`. Sur un autre backend (null) : un buffer neuf à chaque envoi. Le
  remplacement est tout ou rien : tous les buffers neufs sont faits avant d'échanger, et un échec rend ceux déjà faits en gardant les anciens. La façade les lit par un vertex array
  du périphérique (`GlInterop.vertexArray` → `FacadeVertexArray` : formats posés en DSA, rien de lié à la création ; attributs activés par la
  façade pour le VAO de ressource, à la création pour `VertexArray`), supprimé par `destroyLater`. `VertexArray.create` prend le périphérique
  du contexte, ou celui qu'on lui donne (`create(device, …)` : l'appli `apicheck`, qui fait le sien) ; un attribut sans `VertexFormat`
  est refusé (les appelants n'ont que des floats).
- **Programmes** : `ResourceProgram` lie toujours par la façade (attributs par nom, `glValidateProgram`), puis le périphérique l'adopte
  (`GlInterop.adoptProgram`) : un `ShaderProgram` hérité dont la réflexion est lue sans rien changer. Écart avec la ligne R2.6 : ses samplers
  gardent les unités que la façade leur donne, pas celles du set 1, donc `pipeline()` le refuse (`loadProgram` pour une pipeline) ; une
  réflexion impossible (struct dans struct, plus de 16 unités) donne une réflexion vide. Si l'adoption échoue, la façade garde le programme et
  le supprime comme avant. Sous un autre backend, rien n'est fait.
- **Accesseurs** : `getRendererId()` (textures), `getGLID()` (VAO), `getOpenGlId()` (VBO), `getVertexArrayId()`/`getBufferId()` (`VertexArray`)
  restent, `@Deprecated` vers `getTexture()`, `getStreamBuffer()`/`getIndexBuffer()`, `getBuffer()`, `getVertexBuffer()` et `GlInterop.glName` ;
  `ResourceProgram.getShaderProgram()`.
- **Destruction** (point (1) de R2.5) : `removeContext()` rend les objets par `destroyLater` (tout fil), `removeContextToLate()` les oublie
  (le périphérique abandonné les a marqués). `cleanUp()` reste sur le fil de rendu par `deferDestruction`, contrat inchangé : un objet libéré
  attend 2 frames de `deferDestruction` puis 2 de `destroyLater`. Coût accepté ; raccourcir demande de revoir chaque `cleanUp`.
- **Erreurs** : `GlDevice` vide les erreurs GL laissées par la façade avant de créer (`drainErrors`), que `checkCreation` prenait
  pour les siennes, et coupe une étiquette trop longue à `GL_MAX_LABEL_LENGTH` (`fitLabel`). Un `glGetError` est un point de synchronisation
  du pilote et la façade refait plusieurs buffers par mise à jour : vidage, contrôle et étiquettes (`glObjectLabel`) ne tournent qu'en
  debug (`-Dgale.debug=true`, alias `gale.glDebug`, ou un contexte de debug : `GL_CONTEXT_FLAG_DEBUG_BIT`), `GlDevice.checksCreations()` ; `tools/gl-device-check.sh`
  tourne en debug, `render-api-check.sh` en release.
- **`VertexArray`** suit le périphérique du contexte (`create(stride, …)`, pas `create(device, …)`) : après une reconstruction du contexte
  (périphérique abandonné) il refait son vertex array sur le nouveau, renvoie ce qu'un envoi `staticDraw`/`dynamicDraw` portait (une copie
  du tas est gardée pour cela) ; un envoi `streamDraw` est à renvoyer par l'appelant. Sans périphérique utilisable, ni envoi ni dessin ;
  jamais de dessin sans buffer de sommets. `upload`, `setIndices` et `destroy` tiennent le même verrou, `getBufferId` est un simple
  accesseur du nom gardé. `validate` refuse ce que `layout` refuse (court, octet, entier lu en flottant, deux à quatre `UNSIGNED_INT` :
  `VertexFormat` n'a que `UINT`) ; `Attribute.integers(UNSIGNED_INT, n > 1)` est refusé tout de suite.
- **Non migrés** : `ResourceTexture` (déprécié, mipmaps), `ResourceColored3DObject` (attributs du client sur le VAO 0), `ResourceShader`
  (ses objets ne vivent que le temps du lien), et les ressources d'ewol, ege, eMapRender, loader3d (R4).

**Ce que R2.7 doit savoir** : (1) le périphérique est requis : une nouvelle fenêtre le fait avant le premier `updateContext` des ressources,
et arrête l'application si elle ne le peut pas. (2) Les ressources relisent `ResourceManager.getRenderDevice()` à chaque `updateContext` :
un nouveau contexte passe par `operatingSystemOpenGlContextDestroy` (abandon, `removeContextToLate`), puis le nouveau périphérique refait
leurs objets. (3) Un test sans écran donne un `NullDevice` au `ResourceManager` : textures, buffers et VAO s'y font, `ResourceShader` appelle
encore GL (ne pas lancer l'`updateContext` d'un programme réel sans contexte). (4) `VertexArray.upload` réécrit sur place le buffer d'un
maillage `streamDraw`/`dynamicDraw` quand il tient ; `LitMeshRenderer` envoie à chaque dessin : sa place est l'anneau
(`transientVertices`) en R4, pas dans `VertexArray`, car le même `Usage.streamDraw` y sert aussi à des maillages gardés plusieurs frames. (5) Une fenêtre qui n'a pas pu faire son périphérique ne doit appeler ni le dessin de l'application ni `updateContext` : `ContextLWJGLAWT.paintGL` s'arrête là (`noRenderDevice`), `stop(1)` n'agissant qu'à la boucle suivante.
(6) `VertexArray.create(stride, …)` relit `GaleContext.getRenderDevice()` à chaque envoi et dessin : un backend qui change de périphérique doit passer par `setRenderDevice` (après `abandon()` de l'ancien).

**R2.7, faits (2026-12-03).** Vérifiés par `HeadlessApiCheckTest` (null + headless, 3 frames de l'appli `apicheck` en mode API
par `Gale.run`), `HeadlessWindowTest`, `BackendsTest`, `RenderApiLwjglRatchetTest` (étendu à `window` et `context`),
`tools/gl-device-check.sh`, `tools/render-api-check.sh`, les 5 scènes à 0 px (fuzz 0) et eMapFactory démarré sous Xvfb (sa capture
après 20 s égale au pixel celle du gale d'avant R2.7).

- **Paquets** : `render.RenderApi` (`OPENGL`, `VULKAN`, `NONE`), `render.RenderBackendProvider` ; `window` (`WindowBackend`,
  `WindowBackendProvider`, `WindowConfig`, `WindowListener`, `FrameDriver`, `RenderSurface`, `SurfaceListener`), `window.awt`
  (`AwtWindow`, `AwtWindowProvider`, `AwtSurface`, `AwtSurfaceFactory`, `TypedCharacters` déménagé), `window.headless`
  (`HeadlessWindow`, `HeadlessWindowProvider`) ; `render.gl.GlBackendProvider`, `render.gl.GlAwtSurface` (+ `GlAwtSurfaceFactory`) ;
  `render.nil.NullBackendProvider` ; `context.WindowContext`, `context.Backends`. `ContextLWJGLAWT` est supprimé (aucun module ne le
  nommait). Aucun `org.lwjgl` dans `window`, `context` ni `render` hors `render.gl` (cliquet, sources et classes).
- **Découverte et choix** : trois services dans `src/resources/META-INF/services` (`RenderBackendProvider` : `gl`, `null` ;
  `WindowBackendProvider` : `awt`, `headless` ; `window.awt.AwtSurfaceFactory` : le canvas GL) ; gale n'a pas de `module-info`.
  `ServiceLoader.load(X.class, X.class.getClassLoader())`. `Backends.select()` : `-Dgale.backend`, sinon la priorité la plus haute
  qui dessine (jamais `null`) ; puis `-Dgale.window`, sinon la priorité la plus haute qui montre l'API du backend (`awt` pour `gl`,
  `headless` pour `null` : AWT n'a pas de surface `NONE`) ; noms en minuscules, espaces ignorés. Nom inconnu, ou fenêtre qui ne
  montre pas l'API (`headless` + `gl`, `awt` + `null`) : `IllegalArgumentException` avec les noms disponibles ; sans aucun fichier de service (jar « shadé » ou jlinké qui les a perdus) le
  message nomme les fichiers `META-INF/services/…` manquants. `Gale.run` la relève en `GaleStartException` (non contrôlée), avant tout
  démarrage (ni contexte global, ni thread périodique) : les appelants (`Ewol.run`, les `main`) ignorent la valeur rendue, un -1
  les laissait finir avec le code 0 ; seul le code de sortie d'une fenêtre headless est rendu par `Gale.run`.
- **Écarts avec §6** :
  - `GaleContext` reste abstraite, inchangée pour ses sous-classes (ewol, `GaleContextTest`) : c'est `WindowContext extends GaleContext`
    qui possède la fenêtre et le backend ; ses `*ThreadGUI`, `isGrabPointerEvents` et `getMonitors` délèguent à la fenêtre.
  - `WindowBackend` : `open(config, api, listener)`, `surface()`, `int run(FrameDriver)` (le code de sortie quand la boucle tourne sur
    l'appelant, 0 pour AWT qui finit le processus), `setTitle`, `setSize(Vector2f)`, `setPosition`, `setMonitor`, `setFullScreen`,
    `grabPointer`, `isPointerGrabbed`, `monitors`, `close` : ce qu'AWT faisait. Ni `setCursor` (AWT ne l'avait pas, `GaleContext`
    journalise toujours « NOT implemented »), ni `framebufferSize` (la taille arrive par `WindowListener.resized`).
  - `GlSurface` et `VulkanSurface` attendent S1 et R6 : sur AWT le canvas possède son contexte, `getProcAddress` et `createSurface`
    n'y servent pas. À la place, `RenderSurface` (`api`, `isValid`, `runWithContext`) et, côté AWT, `AwtSurface` (`component`, `render`).
    Le rappel de frame est un `SurfaceListener` (`surfaceCreated`, `boolean drawFrame`) donné à la création du canvas, et non
    `runFrame(Runnable)` : le canvas n'échange ses tampons que si la frame a dessiné, comme avant.
  - Pas de repli « un backend échoue → le suivant » : le périphérique GL naît dans `initGL`, au premier `render()` du canvas, bien
    après le choix, et son échec arrête l'application (règle R2.6). Le repli de R6 (Vulkan → GL) se fera avant d'ouvrir la fenêtre,
    une autre API voulant une autre surface.
- **Le périphérique** : `FrameDriver.surfaceCreated()` (dans `initGL` pour GL, au début de `run` en headless) abandonne celui d'un
  contexte mort (`operatingSystemOpenGlContextDestroy`), puis `backend.create(window)` ; `GlBackendProvider` ajoute au message de la
  `RenderException` la version et le moteur GL. En échec : `noRenderDevice`, journal, `stop(1)` ; `canDraw()` faux, la fenêtre ne
  dessine plus rien, ni le redimensionnement, jusqu'à l'arrêt. Sous AWT `onCreate` tourne avant le premier `initGL` (comme avant) :
  un appelant de l'API fait ses objets au premier `onDraw` (`ApiCheckApplication`).
- **La façade sous un autre backend** : `GaleContext.usesFacade()` (vrai par défaut ; `WindowContext` : API `OPENGL`) coupe les appels
  de gale lui-même (l'effacement avant `RUNNING`, `flushFacade`, `OpenGL.threadHasContext` à la fermeture). Le reste de la façade appelle toujours GL.
- **Headless** : la boucle tourne sur le fil de `Gale.run` (fil GUI et de rendu ; le `NullDevice` s'y lie) : `surfaceCreated`, puis
  événements, frame, événements, une attente d'une frame si rien n'a été dessiné, jusqu'à `stop` ; une exception de frame finit
  l'application (-1, la boucle est quittée aussitôt, les actions en file sont perdues, comme au tour suivant d'AWT) ; puis `shutdown`
  (périphérique fermé sur son fil ; une exception ici donne aussi -1 et va au gestionnaire d'exceptions, comme sous AWT) et `Gale.run`
  rend le code, sans `System.exit`, après avoir rendu son nom au fil appelant et vidé le contexte statique. La taille
  demandée est annoncée à l'ouverture (`resized`), donc donnée au périphérique dès la première frame.
- **`apicheck`** : `Scene` et `ApiGrid` prennent un `RenderDevice` ; `ApiGrid.record(frame, …)` enregistre la grille dans une frame
  ouverte par un autre (gale) ; `ApiCheckApplication` est le mode API (cellule 7 sans le dessin de la façade, relecture lue à la
  frame suivante). Sur null, `ApiCheckReflections` donne les réflexions : les héritées comme `LegacyReflection` les ferait,
  `litShadow` depuis les fixtures commises. `render-api-check.sh` dessine comme avant (0 px, deux passages identiques).
- **Petits écarts** : `setFullScreenThreadGUI` ne republie plus `setFullScreen` (l'ancien code se reposait dans la file ; le plein
  écran d'AWT reste ce qu'il était : `setUndecorated` sur une fenêtre affichée lève toujours) ; les journaux viennent de
  `WindowContext` et `AwtWindow` ; le `println("Hello JOGL !")` est parti.

**Ce que R2.8 doit savoir** : (1) sous `-Dgale.backend=null`, une application qui touche la façade (`OpenGL.*`, `ResourceProgram`,
`ResourceShader`, ewol, dementia) lève faute de contexte GL : « ne fait rien sous null » est ce qui rendra headless les vraies
applications ; `GaleContext.usesFacade()` est l'endroit où gale le sait déjà (à garder pour son `flush`, ou à remplacer par la façade
elle-même). (2) Sous null, `loadProgram` rend une réflexion vide hors `registerProgram` : le test la donne par l'application
(`ApiCheckApplication(frames, prepare)`) ; une vraie application sous null aura besoin que `NullDevice` lise les `.refl.json` des sorties
de build. (3) `RenderApiLwjglRatchetTest` couvre `render` (hors `gl`), `window` et `context` : le cliquet de la façade amincie peut s'y
ajouter. (4) Après un `Gale.run` headless le contexte statique est vide (`GaleContext.getContext()` rend null) : un test garde son contexte ou son application. (5) L'API courante se lit par `((WindowContext) GaleContext.getContext()).getRenderBackend().api()` : c'est ce que la façade
regardera pour lever sous Vulkan et ne rien faire sous null (les contextes des tests, `GaleContextTest`, ne sont pas des `WindowContext`).

**R2.8, faits (2026-12-03).** Vérifiés par `FacadeModeTest` (chaque entrée publique de la façade et de `GlInterop`, par réflexion :
sous Vulkan elle lève, sous null elle n'appelle pas GL (celles de `GlInterop` qui atteignent GL lèvent `IllegalStateException`), car un
appel qui atteindrait LWJGL sans contexte ferait tomber la JVM du test, sans dire quelle entrée : chacune est écrite sur stderr avant
d'être appelée ;
les valeurs par défaut, le suivi, le refus dans une passe), `HeadlessFacadeTest` (une appli sur la façade seule : `ResourceProgram`,
VAO, `ResourceTexture2`, `ResourceTexture`, cube, `ResourceColored3DObject`, `VertexArray`, un framebuffer fait par la façade, pile de
matrices, drapeaux, `StateScope`, 4 frames sous null + headless ; puis un backend de test qui dit `VULKAN` sur un `NullDevice`),
`HeadlessWindowTest`, `HeadlessApiCheckTest`, les cliquets, `tools/gl-device-check.sh`, `tools/render-api-check.sh`, les 5 scènes à 0 px.

- **Où vit l'API** : `backend3d.FacadeMode`, un statique volatile (`OPENGL` avant toute fenêtre), posé par `WindowContext` depuis
  `backend.api()` à l'ouverture et rendu à la fin d'une boucle qui tourne sur l'appelant (headless). Le point (5) de R2.7 est écarté :
  lire `GaleContext.getContext()` à chaque appel coûte, le contexte est vidé après un run headless, et ceux des tests ne sont pas des
  `WindowContext`. En tête des entrées qui appellent GL, `FacadeMode.callsGl()` (vrai sous OpenGL, faux sous null, lève sinon) ; en
  tête des autres (matrices, accesseurs, `lock`, aides de buffers), `FacadeMode.check()`. Sous OpenGL rien ne change.
- **Sous null**, la façade suit ce qu'on lui dit (ses accesseurs rendent l'état suivi, `StateScope` le restaure) et ses requêtes
  rendent des valeurs saines : noms jamais 0 (un compteur), framebuffer complet, programme lié (`ProgramStatus(true, 2, "")`),
  emplacements 0, une image noire transparente pour `readPixels`, `maxSamples` 4. Gale l'appelle comme sous GL
  (`usesFacade()` suit `FacadeMode.isUsable()`, l'override de `WindowContext` est parti : `lock`, matrices, `flush`,
  `threadHasContext`), donc un run headless suit les chemins de code de GL. `ResourceProgram` ne lie rien (comme depuis R2.6 hors GL :
  ses uniforms ne font rien), `ResourceShader` lit sa source ; textures et VAO font leurs objets sur le `NullDevice`, le VAO ne lie
  rien sans vertex array de la façade, `ResourceTexture` (dépréciée) saute ses appels bruts, un `VertexArray` ne tient aucun objet
  (envois et dessins ne font rien ; avant, il levait sans `GlDevice`). Sous null, les entrées de `GlInterop` qui appellent GL
  (`adoptProgram`, `wrap`, `vertexArray`, `uploadForFacade`, `uploadBufferForFacade`, `currentTarget`, `glName(texture, sampler)`)
  lèvent `IllegalStateException("... the null backend has no OpenGL device ...")` avant tout appel brut (`requireOpenGl`, sur
  `FacadeMode.callsGl()`) ; les autres (`glName` d'un objet, `capacityFor`, `fitsInPlace`) ne font que `check()`. Aucune ne s'atteint
  aujourd'hui, un périphérique non GL échouant au cast d'abord, et les ressources regardent le périphérique avant elles. Les
  emplacements d'uniform et d'attribut valent tous 0 sous null : sans effet, rien ne les lit.
- **Le mode est rendu quoi qu'il arrive** : `WindowContext` le rend si `window.open` ou `start2ndThreadProcessing` lèvent, si
  `window.run` lève, et à la fin d'une boucle qui tourne sur l'appelant. Une boucle abandonnée (un `assertTimeoutPreemptively`) ne le
  rend pas : les classes de test qui ouvrent un contexte ou posent le mode portent `@ExtendWith(FacadeModeGuard.class)`
  (`org.atriasoft.gale.test`), qui remet `OPENGL` après chaque test et échoue s'il l'a trouvé changé.
- **Sous Vulkan**, chaque entrée de la façade et de `GlInterop` lève `IllegalStateException("OpenGL facade used under backend vulkan
  (OpenGL.clear): draw through the render API ...")` ; l'entrée nommée est la plus externe de la façade dans la pile (`StackWalker`,
  sur le chemin d'erreur seulement). Gale n'appelle plus du tout la façade (`usesFacade()` faux, `ResourceManager.onRenderThread()`).
- **Branchée sur `GlDevice`** : inchangé depuis R2.3 (son suivi est `GlStateCache.shared()`, celui du périphérique).
- **Refus dans une passe** : gardé, et étendu à `glDeleteFramebuffers` du framebuffer de la passe et de celui qui est lu (GL lierait 0 à sa place). Écart :
  les passes du `NullDevice` ne posent pas `GlStateCache.passOpen`, le refus n'est donc pas exercé sous null.
- **`@Deprecated`** sans `forRemoval` sur `OpenGL` : javac le note dans chaque module, aucun ne compile en `-Werror` ni `-Xlint`, aucun
  `@SuppressWarnings` ajouté.
- **Cliquets `FacadeRatchetTest`**, un par module et autonome comme `LwjglImportRatchetTest` : `OpenGL.` et `GlInterop.` comptés dans
  `src/main`, mot entier, hors commentaires, chaînes et blocs de texte (les lignes `import` ne comptent pas, `OpenGL::x` compte comme `OpenGL.x`, un `import static` de `OpenGL` ou de `GlInterop`, n'importe quel
  membre ou `*`, fait échouer le cliquet tout de suite : il cacherait les usages) ; au-dessus
  du plafond il échoue (« draw through the render API », avec les fichiers qui en ont le plus), en dessous il demande d'abaisser le
  plafond. Plafonds (`OpenGL.` / `GlInterop.`, révisés après les règles ci-dessus : les imports
  de types imbriqués ne comptent plus) : gale 188 / 21 (hors `OpenGL.java` et `GlInterop.java`), ege 188 / 0, dementia 241 / 0,
  eMapRender 5 / 0, loader3d 0 / 0, eMapFactory 16 / 0, eMapFactoryZeroK 26 / 0. **ewol** (107 `OpenGL.` ce jour) n'en a pas
  encore : sa refonte est en cours ailleurs, son cliquet est à ajouter quand elle aura atterri. big-bang n'a qu'un commentaire.

**Ce que R2.9 doit savoir** : (1) `GlInterop.currentTarget(GlDevice)` ne prend pas de `NullDevice` : sous null (et sous Vulkan), le
ciel doit savoir faire sans (tester `context.getRenderDevice()` avant), sinon dementia ne tournera pas headless. (2) Sous null,
`NullDevice.loadProgram` rend toujours une réflexion vide pour un programme natif (point (2) de R2.7, non fait ici) : pour `sky.vert/frag`
sous null, `NullDevice` doit lire les `X.vert.refl.json` / `X.frag.refl.json` des sorties de build. (3) Le cliquet de dementia passera
de 0 à 1 `GlInterop.` (le `currentTarget` prévu) : relever ce plafond-là sciemment, et abaisser celui d'`OpenGL.` de ce que le ciel
quitte (le test donne le compte). (4) `FacadeMode` suit `WindowContext` ; un test qui pilote un `GaleContext` à la main tourne sous
`OPENGL` sauf `FacadeMode.set(...)` (à rendre à la fin, comme `FacadeModeTest`) ; toute classe de test qui ouvre un `WindowContext` ou
pose le mode porte `@ExtendWith(FacadeModeGuard.class)`. (5) Les 7 cliquets sont identiques (paquet, plafonds et seuil de fichiers
mis à part) : une règle qui change se change dans les 7, un `import static` de la façade n'est pas permis (écrire `OpenGL.x`, ou
mieux passer par l'API).

**R2.9, faits (2026-12-03).** gale `a29a4eb`, dementia `c2b07cff` (le pom) et `26671d92` (le ciel). Vérifiés par
`SkyRendererTest` (dementia, `NullDevice` : une passe et un dessin par vue, objets rendus), `NullDeviceNativeProgramTest` (gale),
les cliquets, `tools/gl-device-check.sh`, `tools/render-api-check.sh`, et les 5 scènes à **0 px avec `REF_FUZZ=0 REF_MAX_PIXELS=0`**
du premier coup (puis de nouveau sous `-Dgale.glDebug=true` et `MESA_DEBUG=1`).

- **Disposition** — *écart avec §2.7 et la ligne R2.9* : pas de set 0. Les 12 valeurs vont dans le **bloc `Draw` du set 2** (anneau,
  `setDrawUniforms`, aucun `ResourceSet`) : `in_invProjection`, `in_invView`, puis les `vec3`/`vec4` du ciel, `in_sunRadius` logé
  dans le bourrage de `in_pathPole` (std140, 260 o, point 16). Le set 0 n'admet que `gale:view_scene.glsl` (`ShaderRules`), dont le
  `View` n'a ni les inverses ni les couleurs du ciel ; et le ciel change à chaque vue d'une frame (vue principale, puis chaque inset du
  champ de tir), la fréquence du set 2, pas celle d'un bloc statique du set 1 (un envoi par frame). Les inverses restent calculées sur
  le CPU (`Matrix4f.invert`) : `inverse()` en GLSL changerait des pixels. Quand R4 décidera ce que les modules ajoutent à la vue
  (soleil, brouillard), les couleurs du ciel pourront monter au set 0.
- **Shaders** : mêmes expressions ; l'attribut inutilisé `in_texCoord` est parti. Le GLSL de SPIRV-Cross garde l'ordre des opérations
  et écrit les constantes au flottant près (`wedge` replié par glslang en `0.52359879016876220703125`, la valeur que Mesa replie depuis
  le source hérité ; `mix(a, b, vec3(t))` au lieu de `mix(a, b, t)`) : 0 px sur llvmpipe.
- **Pipeline** : `TRIANGLES`, `RasterState.DEFAULT` (aucun culling), `DepthState.OFF`, `BlendState.OPAQUE` ; 4 sommets `FLOAT3` et 6 index
  `UINT16` en buffers `STATIC`, **les deux mêmes triangles** que la façade (la diagonale partagée tombe aux mêmes pixels).
- **Où dans la frame** : `GameSceneWidget.onDraw`, `LabView` et `InsetRenderer.clear` appellent `SkyRenderer.render` après les
  effacements de la façade, dans la frame de gale (`Gale.getContext().getFrame()`). Une passe `LOAD`/`STORE` (couleur et profondeur)
  par vue sur `GlInterop.currentTarget(gl)` : la fenêtre (`village_day`) ou le FBO MSAA de `SceneTarget` (`night_fog`) ; viewport de
  la façade, scissor = ce viewport borné aux attachements ; la fermeture rend l'état (`restoreForFacade`), une à quatre fois par
  frame (`range` : vue principale + insets). Sous un autre périphérique (`NullDevice`) la passe va dans `frame.window()`. Les objets
  naissent au premier dessin sur le périphérique de la frame, renaissent s'il change, partent par `destroyLater` (le programme emmène
  son pipeline ; ceux d'un périphérique abandonné, déjà marqués détruits, sont sautés).
- **Effets de bord** (revu après la relecture) : l'ancien `render` appliquait les drapeaux en attente (`updateAllFlags`) et remettait
  `blendFuncAuto` ; la première version du nouveau ne le faisait plus, si bien qu'une fonction de mélange laissée par un dessin précédent
  survivait aux frames où le ciel passait. `SkyRenderer` les refait donc après la passe sous OpenGL (rien sous un autre moteur : la
  façade n'y fait rien). 0 px dans les 5 scènes : aucun appelant ne s'en servait (le labo n'est pas couvert).
- **Corrections de relecture** : `SkyRenderer.ready` ne désigne le périphérique qu'après une construction complète, attrape toute
  `RuntimeException` (un `IllegalArgumentException` d'un `pipeline` ou d'un `createBuffer` ne s'échappe plus), rend les objets à moitié
  construits, journalise une fois et ne dessine rien (au lieu d'un NPE à chaque frame). `NullDevice.loadProgram` refuse, comme `GlProgram`,
  une source `#version 450` sans sortie (message commun, `NativeOutputs.rejectUnbuilt`) au lieu de lui donner une réflexion vide.
- **Construction** : le pom de dementia copie l'exécution `shader-build` de gale (§5.2) ; construire dementia exige désormais `glslc`
  et `spirv-cross`. `NullDevice.loadProgram` lit les `.refl.json` d'un programme natif (après `registerProgram`, qui garde la main), avec
  les contrôles du `GlDevice` (un seul étage natif, sorties périmées, édition de liens), communs dans `render.shader.NativeOutputs`.
- **Cliquets de dementia** : `OpenGL.` 241 → 229 (les 12 appels de l'ancien ciel) puis 231 (`blendFuncAuto` et `updateAllFlags` refaits après la passe), `GlInterop.` 0 → 1 (le `currentTarget` du ciel).
- **Erreurs GL** (capture `-Dgale.glDebug=true` + `MESA_DEBUG=1`) : aucune du ciel. Seule `GL_INVALID_VALUE in glDrawArrays` paraît,
  **antérieure** : le `Spacer` d'ewol dessine un `CompositingDrawing` vide (`renderArrays`, `vertexCount` = -1), 21 fois dans le menu de
  `village_day`, avant comme après R2.9 (sonde sur la pile, comptes égaux). Mesa n'imprime une erreur que si le drapeau est libre : les
  `glGetError` de `drainErrors` avant les 4 créations du ciel en font imprimer une de plus (3 → 4), sans erreur de plus. À corriger dans
  ewol (hors de ce lot). **Corrigé** par ewol `187f27e` (pas de `glDrawArrays` pour une couche sans sommet) : la même capture du menu, avec ewol 187f27e installé, ne
  compte plus aucun `GL_INVALID_VALUE` (0 au lieu de 21).

**Ce que R2.10 / R4 doit savoir** : (1) `GlInterop.Target` n'a pas de scissor : le ciel prend son viewport (les appelants n'ont qu'un
scissor égal au viewport, ou coupé) ; un appelant dont le scissor de la façade est plus petit que son viewport demande que `Target` le
porte, avec l'état de son test. (2) `currentTarget` sur un FBO interroge ses attachements à chaque appel (`glGetNamedFramebufferAttachmentParameteri`,
`glGetTextureLevelParameteri` ou `glGetNamedRenderbufferParameteri` : une dizaine de requêtes) et fait deux `GlTexture` : bon marché sur
Mesa, mais une synchronisation sous un GL à fil (glthread) ; un cache par framebuffer si cela se voit au profil (non mesuré ici).
(3) Une passe par vue coûte l'instantané et `restoreForFacade` (un diff) à la fermeture ; non mesuré, négligeable à 1 à 4 passes par
frame, à surveiller quand des dizaines d'appelants ouvriront chacun la leur : en R4, le propriétaire de la passe (la scène) la tient et
le ciel devrait recevoir un `RenderPassEncoder` plutôt qu'ouvrir la sienne. (4) Hors GL il n'y a pas de « cible courante » : sous Vulkan
le ciel ne saura où dessiner qu'une fois les passes de la scène sur l'API (pilote 3 : `SceneTarget` + `FogRenderer`). (5) Un programme
qui n'a que le set 2 est l'appelant le plus simple : `UniformData.forBinding(2, …)` + `setDrawUniforms`, et `set(ref, Color)` écrit le
`vec3` d'un membre `vec3`. (6) `mvn test` de dementia exige les sorties du ciel : avec `-Dexec.skip=true` sur un `target` propre, `SkyRendererTest`
échoue (pas de `sky.vert.spv` : le `NullDevice` refuse la source native, « run the shader build ») ; un test sous `NullDevice` résout ses URI comme le jeu (`Uri.setApplication`). (7) Les images ne couvrent pas le
labo (`LabView` dessine le même ciel, même schéma que la scène).

**R4 pré-pilote, faits (2026-12-03).** Les points (1) à (4) ci-dessus. gale `b6b69b3` (compte des restitutions), `800acde` (scissor
de `Target`), `b68bb6e` (cache de `currentTarget`) ; dementia `c5dac7ae` (le ciel coupe comme la façade), puis la passe de vue
(`ViewPass`). 5 scènes à **0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`)** après chaque commit de comportement, puis de nouveau sous
`-Dgale.glDebug=true` + `MESA_DEBUG=1` : aucune erreur GL, aucun « changed without the facade telling it ».

- **(1) Scissor** : `GlInterop.Target` porte `scissorTest` (le drapeau *demandé* à la façade, celui que son prochain dessin applique)
  et `scissor` (la boîte du suivi), et `clip()` : la boîte coupée à la cible si le test est demandé, toute la cible sinon. Le ciel ne
  déduit plus sa boîte de son viewport. Un inset sans brouillard (viewport = scissor = son rectangle) et la vue principale (test coupé)
  donnent les mêmes pixels.
- **(2) `currentTarget` bon marché** : le framebuffer et le viewport viennent du suivi (`GlStateCache`), plus de `glGet` ; les vues
  d'un framebuffer de la façade sont gardées par `ForeignTargets` (une par `GlDevice`, écouteur `GlStateCache.FramebufferListener`)
  jusqu'à ce que la façade y attache autre chose, le supprime, ou redonne un stockage à (ou supprime) une texture ou un renderbuffer
  qu'il tient (crochets dans `OpenGL` : `glGen`/`glDeleteFramebuffers`, `glFramebufferTexture2D`/`Renderbuffer`, `glBindRenderbuffer`,
  `glRenderbufferStorage(Multisample)`, `glDeleteRenderbuffers`, les 6 `texImage2D`, la suppression d'une texture). Sous
  `checksCreations()` (debug), chaque appel relit et compare : un changement non dit est journalisé (erreur) et la lecture fraîche
  gagne. **Mesure** (`GlDeviceSmoke`, llvmpipe, 20 000 appels sur un FBO de la façade, texture couleur + renderbuffer de profondeur, hors debug) : 1336 à 1455 ns par
  appel avant (≈ 13 `glGet` et 2 `GlTexture`), **230 à 259 ns** après (0 `glGet`, 0 objet sur un succès du cache) ; ≈ 2190 ns
  sous debug (relecture vérifiée).
- **(3) La passe appartient à la vue** : dementia `ViewPass` (`AutoCloseable`). La scène (`GameSceneWidget`), chaque inset
  (`InsetRenderer.clear`) et le labo (`LabView`) l'ouvrent une fois la vue effacée par la façade et la ferment avant leurs dessins
  par la façade ; le ciel dessine par `ViewPass.encoder()` et n'ouvre plus de passe. Sous GL la passe est en `LOAD`/`STORE`, la cible
  lue à la première demande, la passe commencée au premier dessin (une vue sans dessin de l'API ne coûte rien), et sa fermeture fait la
  restitution, puis `blendFuncAuto` + `updateAllFlags` (comme avant). Les dessins de la façade restent **après** la passe : dedans, ils
  ne tiennent pas (les ombres d'`EngineShadow` dans `env.render` et la résolution du brouillard lient des framebuffers, refusés dans une
  passe) et coûteraient plus (chaque `setViewPort` de la façade dans la passe est défait à sa fermeture). Une passe par frame est
  impossible : les insets ont chacun leur viewport, et ceux sous brouillard leur `SceneTarget`. **Mesure** (compteur
  `GlStateCache.handBackCount()`, restitutions par frame dans la capture) : `village_day` 1, `night_fog` 1, `menu` 0, `range` 3,
  `range_impacts` 3, **avant comme après** : c'est le plancher (une par vue suivie de dessins de la façade) ; ce qui change, c'est qu'un
  deuxième dessinateur migré dans la même vue n'en ajoute plus. Cliquets dementia inchangés (`OpenGL.` 231, `GlInterop.` 1 : les
  appels ont suivi la passe du ciel vers `ViewPass`; 227 depuis la relecture ci-dessous), gale inchangés (188 / 21).
- **(4) Hors GL** : la couture est `ViewPass.open(x, y, w, h, couleur)` : sans façade (null aujourd'hui, Vulkan plus tard), la passe va
  dans `frame.window()` au rectangle de la vue (viewport ; la même boîte coupée à la fenêtre pour scissor et `area`), en `CLEAR` à la
  couleur de la vue et profondeur 1, ouverte tout de suite (l'effacement est celui de la vue) ; `ViewPass.onTarget(device, frame,
  couleur, profondeur, w, h, rect, couleur)` prend n'importe quelle cible de l'API (`ViewPassTest`, `NullDevice`). Rien dans gale :
  la cible de fenêtre existe (`Frame.window()`), et il n'y a pas d'autre « cible courante » à donner sans façade.

**Relecture du pré-pilote, faits (2026-12-03).** gale `4e82ac4`, `8432fd2`, `132dbab` ; dementia `6b3717a7`, `4dfa9b68`, `a3d59937`.

- **Restitution avant les crochets d'attachement** : `glFramebufferTexture2D`, `glFramebufferRenderbuffer`, `glBindRenderbuffer`,
  `glRenderbufferStorage`, `glTexImage2D` (3 formes) et `glTexSubImage2D` (2) appellent `handBack()` en tête, comme les autres entrées :
  après un dessin de l'API, la texture liée à l'unité de la façade était celle de l'API et l'image partait chez elle. `GlDeviceSmoke`
  (`tools/gl-device-check.sh`) le fixe : après une passe et une écriture de l'API, chacune de ces entrées rend l'état (`isApiTouched()`
  faux) et le suivi (framebuffer, unité, texture 2D, renderbuffer) égale celui d'OpenGL ; sans les crochets, le test échoue.
  Restent sans `handBack` les `texParameter*` et réglages de texture de la façade (hors du lot).
- **Le scissor de l'effacement** — *choix* : `clip()` donne le drapeau *demandé* (ce que le prochain dessin de la façade applique),
  alors que `OpenGL.clear` efface sous le drapeau *appliqué* (le dernier dessin). Faire dire à `clip()` le drapeau appliqué aurait fait
  dessiner la passe là où les dessins de la façade ne dessinent pas ; l'effacement de la vue appelle donc `updateAllFlags()` avant
  (`ViewPass.clearFacadeView`, que la scène et le labo appellent : plafond de dementia 231 → 227) : l'effacement,
  les dessins et la passe coupent pareil. 5 scènes à 0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`) : aucune ne pose de scissor, donc le gain n'est pas
  couvert par les images.
- **`ViewPass` sans GL** : la couture `ViewPass.FacadeSide` (où la façade dessine la vue, et ce qui finit la passe) laisse tourner la
  branche OpenGL sur un `NullDevice` (`ViewPassTest`) : lecture paresseuse et unique, fermeture de la passe **avant** `blendFuncAuto` puis
  `updateAllFlags`, rien de remis si la passe n'a jamais commencé (vue inutilisée ou sans pixel), `currentTarget` qui lève (la vue est
  vide ensuite au lieu de commencer une passe sur une couleur nulle). L'avertissement « vue hors frame » revient dès qu'une frame est
  revue (il était unique par JVM). `LabView` suit la scène (même ouverture, pas de brouillard) : rien de spécifique, non couvert par les images.
- **Vues gardées d'un framebuffer** : une texture supprimée par la façade (ou par le périphérique) fait relire tout framebuffer qui la
  tient, lié ou non (`attachmentChanged`) ; le trou était un renderbuffer libéré par le périphérique (`GlDevice.attachmentReleased`),
  maintenant dit au cache. Cliquets inchangés pour gale (188 / 21).

**Ce qui reste au pilote 3** (`SceneTarget` + `FogRenderer`) : (a) `SceneTarget` sur des textures de l'API (`RenderTarget` : couleur
MSAA `COLOR_TARGET` `resolveTo` la texture couleur, profondeur `resolveTo` la profondeur en `ANY`), et la scène ouvre sa `ViewPass` dessus
par `onTarget` en `CLEAR` (sans l'effacement de la façade, ni `bindScene`) ; la résolution se fait à la fermeture de la passe. (b) Les
ombres avant la passe de vue (pilote 1 : la passe de profondeur d'`EngineShadow` sortie d'`env.render`), sinon fermer la passe de vue et
la rouvrir en `LOAD` (**fait** par le pilote 1 : « Pilote 1, faits » ci-dessous). (c) Le reste de la vue (`env.render`, obstacles, combat) dans la passe de l'API sur le FBO du périphérique
(règle « façade dans une passe » : permis tant que rien ne lie de framebuffer) ; aujourd'hui il est après elle. (d) `FogRenderer` par
des sets (la couleur et la profondeur résolues échantillonnées) dans une passe de la fenêtre. (e) D'ici là, sans façade, une vue sous
brouillard (scène ou inset) va dans la fenêtre à son rectangle, sans brouillard ; sous Vulkan la scène ne tourne de toute façon pas
(la façade lève au premier `OpenGL.clear`). Non vérifié : le labo (hors images, même schéma que la scène, compilé et non dessiné) ;
Vulkan (non construit).

**R2.10, faits (2026-12-03).** `API.md` (une section « Render API » : périphérique, frames, passes, destruction différée, shaders natifs,
backends, `GlInterop` ; l'effacement sous les drapeaux appliqués ; la restitution des entrées d'attachement ; la capture par la frame),
`RESOURCES.md` (les deux files de nettoyage, la perte de contexte, les programmes hérités adoptés et les natifs), `RUNTIME.md` (échec du
périphérique, `FacadeMode`, `-Dgale.glDebug`, la fermeture de la frame, les deux dialectes GLSL et `shader-check`, les vérifications et
cliquets), la note « fait » de R2 dans `RENDER_BACKENDS.md` (ce qui existe, les écarts, de quoi partent R3 à R7), `gale/CLAUDE.md`
(backends, ligne de ce document). Les documents d'ewol ne sont pas touchés.

R3 n'est plus un lot à part : son outil est R2.2, son intégration aux poms et le portage des shaders suivent chaque
module dans R4.

**Pilotes de R4**, les plus petits qui couvrent un cas chacun, dans cet ordre :

1. **ege, cartes d'ombre** (`ShadowMapResources`, passe de profondeur seule, depth bias, sampler `SHADOW`, cascades en
   ZO) : le propriétaire de passe migre, les lanceurs restent hérités dedans, les récepteurs lisent par `glName` ;
   visible dans `village_day` ;
2. **ewol, `CompositingDrawing`** (`color3` : trois matrices, couleur par sommet ; anneau, push constants, `ALPHA`) :
   la couche UI type, après la refonte d'ewol ; visible dans `menu` ;
3. **dementia, `SceneTarget` + `FogRenderer`** (MSAA, résolution couleur et profondeur, `gl_FragDepth`, plein écran) ;
   visible dans `night_fog` ;
4. **eMapFactory, fil de fer** (`PolygonMode.LINE` et la capacité `wireframe`) ; hors images, vérifié à la main.

**Pilote 1, faits (2026-12-03) : les cartes d'ombre d'ege.** ege `6348da1` (les passes sur l'API), `9ec4a46` (les cartes
dessinées avant la vue), `48e296e` (une passe dont la mise en place lève est fermée ; pas de carte de taille nulle) ;
dementia `9e0a17ae` (la scène et le labo les dessinent avant d'effacer leur vue). 5 scènes à
**0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`)** après chaque commit de comportement ; `village_day` et `night_fog` de nouveau sous
`-Dgale.glDebug=true` + `MESA_DEBUG=1` : aucune erreur GL.

- **Cibles** : chaque `ShadowMapResources` (une par corps × cascade) tient un `RenderTarget` profondeur seule
  (`RenderTargetDesc` sans couleur, `DEPTH24`, 1 échantillon : `DEPTH_TARGET` + `SAMPLED`), fait à la première passe, refait
  par `ensureSize` quand la résolution change (l'ancienne texture part par `destroyLater` : une frame en vol peut encore
  l'échantillonner) et sur un autre périphérique. Une texture 2D par cascade, pas un `TEXTURE_2D_ARRAY` : les récepteurs
  déclarent `sampler2DShadow in_shadowMap[12]` (douze textures : le set 0 binding 1 de `gale:view_scene.glsl`) ; un tableau
  changerait leurs shaders (`sampler2DArrayShadow`). L'ancien `ShadowMapResources.RenderTarget` (l'état de la façade
  capturé) devient `CallerState`, son nom heurtant celui de gale.
- **Passe** : `RenderPassDesc` sans couleur, profondeur `CLEAR 1.0` / `STORE`, aire nulle (toute la carte : viewport et
  scissor de la passe), une par cascade et par frame (`village_day`, `night_fog` : 1 soleil × 3 cascades, 2048²), dans la
  frame de gale (`Gale.getContext().getFrame()`). Hors frame (aucun cas aujourd'hui), pas d'ombre et un avertissement :
  un moteur de bibliothèque qui dessine par l'API ne dessine plus hors d'une frame. La fermeture rend framebuffers,
  viewport, scissor et programme ; ce que le propriétaire a demandé à la façade dans la passe (test de profondeur,
  polygon offset, programme), `CallerState` le rend une fois après la dernière passe.
- **Lanceurs** : inchangés, par la façade dans la passe (règle du §4) : maillages des entités, `ShadowCaster` du terrain
  d'eMapRender, des arbres et des obstacles de dementia, du labo d'ege. Aucun ne lie de framebuffer.
- **Récepteurs** : `EngineShadow.getShadowTextureId(i)` rend toujours un nom GL, lu **une fois par texture** (par génération
  de la cible) par `GlInterop.glName(texture, SamplerDesc.SHADOW)` dans `ShadowMapResources`, qui pose sur la texture les
  paramètres du sampler : linéaire, bord blanc, comparaison `LEQUAL`, ceux de l'ancien `ensureFbo` (plus `WRAP_R`, sans
  effet en 2D). `ShadowRender` (ege, donc dementia), `ComponentRenderTerrain` d'eMapRender et les vignettes de débogage
  n'ont pas changé. Sous le périphérique null : -1, les récepteurs de la façade n'y font rien.
- **Écart 1 : ni `PipelineState` ni `DepthBias`.** Un dessin de la façade applique les drapeaux *demandés* à la façade
  (`updateAllFlags`) ; le biais d'un pipeline n'atteint que les dessins de l'API (`GlStateCache.apply`). Tant que les
  lanceurs passent par la façade, le propriétaire demande donc à la façade, dans la passe, le test de profondeur,
  `polygonOffsetFill` et `polygonOffset(1, 1)`, comme avant ; un pipeline sans dessin de l'API serait du code mort. Il
  viendra avec les lanceurs : `DepthBias(1, 1, 0)` (constante 1, pente 1) est le même `glPolygonOffset(1, 1)` en GL
  (`GlPipelineState` : facteur = pente, unités = constante) ; en Vulkan l'unité dépend du format (D24 ici, §3).
- **Écart 2 : cascades gardées en [-1, 1].** Un dessin de la façade se fait en `glClipControl` [-1, 1] (la restitution le
  remet), même dans une passe de l'API, et la matrice lumière est partagée par les lanceurs (façade) et les récepteurs
  (`projCoords * 0.5 + 0.5`). Une ortho ZO dessinée en [-1, 1] écrirait des profondeurs dans [0,5, 1] (moitié de la
  précision) et les récepteurs compareraient faux : la décision « [0, 1] dessin par dessin » (§7, Q3) ne le permet pas
  sans changer de pixels tant qu'un seul lanceur d'une passe est hérité. Le ZO vient quand **tous** les lanceurs
  dessinent par l'API, avec les récepteurs (`z` gardé tel quel, lint §5.5) : même profondeur fenêtre (§7), 0 px attendu,
  non vérifié.
- **Hors d'`env.render`** : `EngineShadow.renderAhead(camera)` (`Environement.renderShadowMaps(nom)`) dessine les cartes
  tout de suite ; le `render` suivant de la même caméra (dans `env.render`) ne dessine rien (une fois : celui d'après
  redessine ; une autre caméra dessine les siennes). `GameSceneWidget` et `LabView` de dementia l'appellent avant
  `clearFacadeView` : le point (b) du pilote 3 est levé, plus rien dans `env.render` ne lie de framebuffer pour ces vues
  (dementia n'a pas de post-process d'ege). Les insets ne changent pas (sans ombres : `InsetShadows` appelle `render` avec
  leur caméra, sans lanceur, donc sans passe). Le labo d'ege, `Ege3DSceneWidget` (eMapFactory) et les échantillons gardent
  les ombres dans `env.render` (pas de passe de vue). Test : `TestEngineShadowPass` (gale sans écran, `NullDevice` : la
  description des passes, une texture par cascade, la nouvelle résolution, hors frame, `release`, l'ordre).
- **Cliquets** : ege `OpenGL.` 188 → 166, `GlInterop.` 0 → 1 (la lecture du nom, une pour tous les récepteurs) ; dementia
  (227 / 1) et eMapRender (5 / 0, aucun changement de code) inchangés.
- **Coût, mesuré** (sonde locale sur `GlStateCache.handBackCount()`, `village_day` et `night_fog`) : 7 restitutions par
  frame au lieu de 1, **2 par passe d'ombre** (l'ouverture touchait le suivi : framebuffer, scissor et masque de profondeur de
  l'effacement ; la première entrée de la façade dans la passe rendait l'état ; la fermeture, ayant rebindé les
  framebuffers, le rendait de nouveau). **Corrigé après la relecture** (gale `0d5c5ed`, `9c1e8b7`) : **1 par frame** (celle
  de la fermeture de la passe de vue), **0 par passe d'ombre**, mêmes 5 scènes à 0 px. Ce que la passe écrit pour elle seule
  (framebuffers, viewport, boîte de scissor, programme ; à l'ouverture comme à la fermeture) n'est plus une écriture de l'API
  (`GlStateCache.beginOwnWrites` / `endOwnWrites` : pas de cliché de l'état de la façade, la restitution ne rend déjà rien de
  cela) ; l'effacement force le test de scissor, le masque de couleur ou de profondeur, et les remet à leur valeur
  aussitôt après (les mêmes appels GL qu'avant, plus tôt, sans le cliché). Une restitution reste due dès qu'un dessin de
  l'API, une résolution ou un réglage de l'API hors passe écrit : une par passe, à la fermeture, ou à la première entrée de
  la façade si elle vient avant. Chacune est un diff du suivi, sans `glGet` ; non chronométrée seule. Enregistrement des 3
  passes (temps CPU, llvmpipe, sous `gale.glDebug`) : 14 ms (`village_day`), 8 ms (`night_fog`), sans point de comparaison
  mesuré d'avant (le dessin des lanceurs y domine). Les contrôles : `GlDeviceSmoke` (une passe où la façade seule dessine
  n'est pas une restitution, ses masques et son test de scissor sont rendus), `GlStateCacheTest`,
  `render-api-check.sh` (qui échoue toujours si la restitution est vidée : 1024 et 8652 px de différence).
- **Relecture du pilote** (ege `9673ef6`, `bd113ec`, `c56fc8e`) : `TestEngineShadowPass` appelle `release()` sur des cartes
  vivantes (avant, la taille refusée les avait déjà détruites et le test passait même si `release()` ne faisait rien) ;
  une passe dont le dessin lève met `activeShadowCasterCount` à 0 dans le `finally` (les récepteurs ne lient jamais le nom
  d'une texture partie à `destroyLater`) ; une taille que le périphérique refuse n'est journalisée qu'une fois par carte et par
  taille (et non à chaque frame).
- **Viewport et scissor jamais posés par la façade** : le suivi les ignorait (`null`) et la fermeture ne les rendait pas,
  donc la carte 2048² restait le viewport d'un appelant qui n'en avait jamais posé. La première passe fait lire à GL
  (`glGetIntegerv`, une fois) le viewport et la boîte de scissor qu'il a, le suivi les enregistre, et la fermeture les rend.

**Ce que les pilotes 2–4 doivent savoir** : (1) **Un propriétaire migré dont le contenu reste hérité** ne gouverne pas ce
contenu par un `PipelineState` : les dessins de la façade dans sa passe prennent les drapeaux demandés à la façade. Il
les demande dans la passe et les rend lui-même : la fermeture ne rend que framebuffers, viewport, scissor, programme et
l'état propre à l'API. (2) **Une passe où la façade seule dessine ne coûte aucune restitution** (l'ouverture, l'effacement
et la fermeture ne comptent pas comme des écritures de l'API) ; **une passe qui dessine par l'API en coûte une**, à sa
fermeture (ou à la première entrée de la façade si elle vient avant), jamais deux : pour la couche UI d'ewol (pilote 2),
une passe par widget en ferait une chacune dès qu'un dessin de l'API y entre : une passe par fenêtre reste préférable. (3) **`glName(texture, sampler)` écrit des paramètres sur la
texture** : à appeler une fois par texture (et par génération d'une cible), pas par frame ; ils durent, et les réglages
de texture de la façade (bascule de comparaison des vignettes) n'ont toujours pas de restitution (R2.10). (4) **Boîte de
scissor et viewport jamais posés** : la première passe lit ceux de GL et le suivi les garde (voir « Viewport et scissor
jamais posés par la façade ») ; la fermeture rend donc toujours un viewport et une boîte réels, même à un appelant qui n'en
a jamais posé. (5) **Pour le pilote
3** : la passe de vue peut maintenant garder `env.render` (skybox, composants, `ShadowRender` sur les unités 2 et plus),
puis les obstacles et le combat ; seule la résolution du brouillard (`sceneTarget.resolve`, `bindFramebuffer`) doit rester
après sa fermeture. (6) **Récepteurs sur l'API** (avec leurs shaders) : `getCascade(c, k).getResources().getDepthTexture()`
donne la `GpuTexture`, à lier au set 0 binding 1 avec `device.sampler(SamplerDesc.SHADOW)` ; les vignettes prendront
`LINEAR_CLAMP` sur la même texture (§2.3) au lieu de basculer la comparaison ; la validation refusera une carte
échantillonnée dans sa propre passe, ce que l'ordre « ombres d'abord » évite. Non vérifié : les deux labos (hors images,
compilés, même schéma que la scène), eMapFactory (non lancé), Vulkan (non construit).

**Pilote 3, faits (2026-12-03) : `SceneTarget` et `FogRenderer` de dementia.** gale `ec217ac` (une résolution est une écriture propre
de la passe) ; dementia `4af54b0f` (`ViewPass.offScreen`, `handToFacade`), `712fffc4` (le labo), `e401b02f` (la cible et le
brouillard), `7205d9e1` (doc), `c784bcee` (un sample sans résolution de profondeur). 5 scènes à **0 px (`REF_FUZZ=0
REF_MAX_PIXELS=0`)** avant, après le commit de comportement et à la fin ; de nouveau sous `-Dgale.glDebug=true` + `MESA_DEBUG=1` :
aucune erreur GL, aucun « changed without the facade telling it ». Points (a) à (e) du pilote 3 ci-dessus : faits.

- **Cibles** : `SceneTarget` tient deux `RenderTarget` : `sceneTarget.msaa` (RGBA8 + DEPTH24, ou DEPTH32F sur un périphérique qui n'a pas DEPTH24 : lu dans `depthFormats()`, le brouillard ne lit que `.r` ; N échantillons : attachements
  seuls, renderbuffers en GL) quand la fenêtre en a plus d'un, et `sceneTarget` (1 échantillon : `SAMPLED` + `TRANSFER`), que la
  passe de vue remplit par `resolveTo` (couleur, et profondeur en `DepthResolve.ANY` : le blit `NEAREST` d'avant). N = min(fenêtre
  de la frame, `maxSamples`, plafond du réglage) ; sans résolution `ANY` (capacité `depthResolves`), 1. Refaites à une nouvelle
  taille ou sur un autre périphérique, les anciennes par `destroyLater` ; un compteur `generation` dit aux sets qui les
  échantillonnent de se refaire. La fenêtre Xvfb n'a pas de multisample : **les cinq images de référence ne voient que le chemin à 1
  échantillon**, le chemin MSAA l'est par la scène `night_fog_msaa` (suite au pilote 3 : `--capture-samples=N` ou les échantillons
  de la scène font prendre à la cible de la vue principale la fenêtre pour une de N échantillons ; les insets gardent ceux de la
  fenêtre). Avant de l'enregistrer : le code de `e401b02f^` (4 échantillons forcés dans son `SceneTarget`) et le courant dessinent
  `night_fog` à **0 px** l'un de l'autre, octet pour octet, deux fois chacun (llvmpipe est déterministe en MSAA) ; l'expérience
  du pilote 3 avait aussi `village_day` et `range` à 0 px.
  Revue du pilote 3 : la profondeur vient des capacités (ci-dessus), un échec de la construction du brouillard après le chargement
  de son programme se rejoue avec la copie `fogCopy.frag` (une ligne d'erreur), la cible ne détruit pas des textures déjà
  détruites, l'avertissement « profondeur non résolue » est donné une fois par périphérique, et la passe de vue ne stocke plus
  (`DONT_CARE`, invalidation sous GL) les attachements multisample qu'elle résout (0 px).
- **Passe de vue** : `SceneTarget.openPass(couleur)` = `ViewPass.offScreen` : toute la cible en viewport et scissor, `CLEAR`
  (l'horizon, profondeur 1) à l'ouverture, résolution à la fermeture. La vue entière y est : le ciel par l'API, `handToFacade()`,
  puis `env.render`, obstacles et passe monde du combat par la façade **dans** la passe (rien n'y lie de framebuffer ; les ombres
  sont dessinées avant, pilote 1). Plus de `bindScene`, de `resolve`, de `bindFramebuffer` ni de `checkSceneStillBound` : la
  façade a le framebuffer, le viewport et la boîte de la passe (écritures propres dans le suivi partagé) et les retrouve à la
  fermeture. Même chose pour les vues sans brouillard (sur la fenêtre, par `currentTarget`), les insets et le labo.
- **Brouillard** : programme natif (`fog/fogComposite.vert|frag`, repli `fogCopy.frag`, `#version 450`). **Set 1** : couleur et
  profondeur résolues, hauteurs du terrain (`HeightFieldTexture` : texture `R32F` de l'API, un texel de 0 sans nappe au sol),
  `NEAREST_CLAMP`, unités GL 16 à 18 ; un set par cible, refait avec ses textures, rendu quand la cible part. **Set 2** : le bloc
  `Draw` (std140, 1008 o : inverses projection et vue, caméra, distance du ciel, soleil, temps, lueur, ondulation, terrain,
  couche, 16 nappes en trois tableaux). *Décision* : set 2 comme le ciel, ni set 0 (réservé à `gale:view_scene.glsl`, dont le
  `View` n'a pas les inverses) ni bloc statique du set 1 (les valeurs changent à chaque vue d'une frame : vue principale puis
  deux insets au stand de tir). `PipelineState` : quad indexé (4 sommets `FLOAT3` + `FLOAT2`, 6 indices `UINT16`), sans
  culling, `DepthState(test, écriture, ALWAYS)`, `BlendState.OPAQUE` ; `gl_FragDepth` écrit la profondeur de la scène, que la
  passe du dessin soit en [0, 1] ou non (une écriture directe de la profondeur fenêtre). Dessiné après la fermeture de la passe
  de vue, dans une passe à lui (`ViewPass.open` : sous OpenGL le framebuffer, le viewport et la boîte de la façade ; sans
  façade la fenêtre de la frame au rectangle de la vue). L'inverse de projection reste celle de la façade en [-1, 1] (le shader
  reconstruit `depth * 2 - 1`) : la scène est dessinée par la façade.
- **Sans façade** (point e) : une vue sous brouillard va dans sa `SceneTarget`, le brouillard dans la fenêtre : `FogRendererTest`
  (`NullDevice` : une passe et un dessin par vue, le bloc aux offsets de la réflexion, un set par cible refait au
  redimensionnement, repli sur la copie, objets rendus) ; sous Vulkan la scène ne tourne toujours pas (la façade lève).
- **Restitutions** (sonde locale sur `GlStateCache.handBackCount()`, non commise) : `village_day` 1 par frame (inchangé),
  `night_fog` 1 → **2** (l'entrée de la façade après le ciel dans la passe de la scène, puis la fermeture de la passe du
  brouillard), `range` et `range_impacts` 3 → **6** (trois vues sous brouillard × 2). Une par passage de l'API à la façade ;
  l'ancien brouillard, tout en façade, n'en coûtait pas.
- **gale `ec217ac`** : la résolution d'une passe (blits couleur et profondeur) comptait comme une écriture de l'API : une seconde
  restitution à la fermeture quand la façade avait dessiné en dernier, et le test de scissor forcé par le blit restait coupé.
  Elle est maintenant une écriture propre de la passe (`beginOwnWrites`), le test de scissor rendu. `GlDeviceSmoke` le vérifie
  (échoue sans le correctif : 1 restitution, scissor faux) ; `gl-device-check.sh` et `render-api-check.sh` passent.
- **Cliquets** : dementia `OpenGL.` 227 → **165** ; `GlInterop.` reste **1** (`currentTarget` : la fenêtre est le framebuffer
  qu'ewol lie par la façade, où vont les vues sans brouillard, les insets et le brouillard) ; gale inchangé.
- **Non vérifié** : le labo (hors images ; compilé, même schéma que la scène) ; Vulkan (non construit) ; le chemin MSAA
  des insets (leurs cibles prennent les échantillons de la fenêtre).

**Ce que le pilote 4 et R4 doivent savoir** : (1) **Une vue = une passe** tenue par son propriétaire (depuis la relecture du pilote 4, une seule classe : `ege.render.ViewPass`) : les dessinateurs de l'API
d'abord (`ViewPass.encoder()`), puis `handToFacade()` et la façade dedans ; un dessin de l'API après `handToFacade()` reste
possible (le suivi rend l'état à l'entrée suivante de la façade) mais sans le `blendFuncAuto` + `updateAllFlags` de la vue.
(2) **Chaque passage API → façade coûte une restitution** : une vue sous brouillard en a deux ; passer la surcouche (traits,
arme) puis le HUD sur l'API retirerait la seconde. (3) **Un set qui échantillonne une `RenderTarget` doit se refaire quand elle
refait ses textures** : dementia le fait par un compteur de génération et un cache par cible ; un set invalidé par la
destruction de ses textures (côté gale) éviterait que chaque appelant le refasse. (4) **`DepthResolve.ANY` n'est pas acquis** :
GL l'a, le `NullDevice` tout, un backend Vulkan devra le déclarer (`VK_KHR_depth_stencil_resolve`, `SAMPLE_ZERO`) ou la scène
perd son antialiasing sous brouillard. (5) **[-1, 1] → [0, 1]** : le jour où toute la scène dessine par l'API en ZO, la
reconstruction du brouillard (`depth * 2 - 1`) et la projection passée changent ensemble. (6) **`GlInterop.currentTarget`**
reste le seul pont de dementia tant qu'ewol dessine ses widgets dans le framebuffer de la façade ; il part quand la fenêtre de la
frame porte les passes d'ewol. (7) *Fait* : `night_fog_msaa` couvre le chemin MSAA de la cible de la vue principale en permanence. (8) Pour le pilote 4 (fil de fer d'eMapFactory) : rien de
spécifique, sinon le schéma de passe ci-dessus si sa vue migre.

**Pilote 4, faits (2026-12-03) : le fil de fer des éditeurs de carte.** loader3d `45021fe` (le tableau de sommets d'un
maillage) ; ege `6899faa` (la vue d'ege dans une passe de l'API), `86fcf60` (le fil de fer par un pipeline `LINE`), `bb66984`
(le constructeur par shaders retiré) ; eMapFactory `e0081ff` ; eMapFactoryZeroK `c2f4067` (`EgeScene` devient le widget
d'ege au lieu d'une copie), `ca04c95`. Aucun commit de gale : l'API avait tout (`RasterState.polygonMode`, la capacité
`wireframe`, `RenderRules` qui refuse `LINE` sans elle, le « fil de fer » de `render-api-check.sh`).

- **Ce qui a bougé** : plus de `glPolygonMode` ni de `polygonOffset` par la façade. Avant, WIREFRAME mettait toute la scène
  (`env.render`) en `LINE`, et DEBUG_NORMALS_WIREFRAME ajoutait une entité par tronçon dont `ComponentRenderMeshWireframe`
  passait la façade en `LINE` + `polygonOffset(-1, -1)` puis la rétablissait. Après : `ege.render.WireframeRenderer`, un par
  programme et par sorte, partagé par tous les tronçons : `PipelineState(programme hérité, flux 0 à 3 du
  `ResourceVirtualArrayObject`, `TRIANGLES`, `RasterState(NONE, CCW, LINE, DepthBias(-1, -1, 0)` pour la surcouche, largeur 1`),
  `LESS_WRITE`, `ALPHA)`. En WIREFRAME les tronçons portent un `ComponentRenderMeshWireframe` (lignes seules, `terrainFlat.*`)
  à la place du remplissage ; la surcouche blanche garde `wireframeOverlay.*`. Les programmes hérités sont repris tels quels
  (§5.4 : le bloc Draw = leurs uniforms libres ; `in_lights[8]` écrit comme `LightRender`). La projection de la façade passe en
  [0, 1] par `ClipSpace.zeroToOne` (ligne z' = (z + w) / 2 : même profondeur fenêtre, le tampon de profondeur reste partagé avec
  les dessins de la façade).
- **Passe** : `Ege3DSceneWidget.onDraw` dessine les cartes d'ombre d'abord (pilote 1), puis ouvre une `ege.render.ViewPass` (le
  schéma de dementia : commencée au premier dessin de l'API seulement, sous OpenGL sur la cible de la façade lue par
  `GlInterop.currentTarget`, sinon la fenêtre de la frame) ; `env.render(delta, caméra, vue)` la donne aux composants
  (`RenderContext.getViewPass()`) ; `EnginePostProcess` la termine (`suspend()`) avant de lier ses FBO (la façade refuse un
  framebuffer dans une passe ouverte), le dessin suivant de l'API la rouvre en relisant la cible. Les deux éditeurs appellent
  `super.onDraw()`.
- **Sans la capacité `wireframe`** (Vulkan sans `fillModeNonSolid`) : la surcouche n'est pas dessinée (pleine, elle cacherait le
  remplissage), les lignes seules sont dessinées pleines (le terrain reste visible) ; un avertissement par renderer. Sur
  `NullDevice` : `WireframeRendererTest`, `ViewPassTest`, `ClipSpaceTest` (ege).
- **Vérification** : les deux éditeurs sous Xvfb, `-Dgale.glDebug=true` + `MESA_DEBUG=1`, les quatre vues avant et après :
  aucune erreur GL ; **0 px** de différence en FINAL, DEBUG_NORMALS et DEBUG_NORMALS_WIREFRAME ; en WIREFRAME 40 px sur 1,92 M
  d'un niveau de gris (127 ↔ 128), sur des arêtes communes à deux faces de couleurs voisines dont l'égalité de profondeur
  (`LESS`) se tranche autrement avec la projection en [0, 1]. dementia : 6 scènes à 0 px (`REF_FUZZ=0 REF_MAX_PIXELS=0`).
- **Restitutions** (sonde locale sur `GlStateCache.handBackCount()`, non commise) : 0 par frame en FINAL et DEBUG_NORMALS (aucun
  dessin de l'API, aucune passe ouverte) ; **1** en WIREFRAME et DEBUG_NORMALS_WIREFRAME (la façade reprend après les tronçons :
  les autres entités puis `onDrawScene`).
- **Comportement** : en WIREFRAME seuls les tronçons du terrain sont en lignes ; les entités de l'environnement (objets placés)
  restent pleines, la façade ne passant plus en `LINE` (marqueurs et outils, dessinés après la restauration, l'étaient déjà).
  Le dialogue de rendu, qui ne rechargeait pas le sol, le fait quand le mode de vue change (`applyRenderSettings`).
- **Cliquets** : eMapFactory `OpenGL.` 16 → **2** ; ZeroK 26 → 16 (la copie retirée) → **2** ; ege `OpenGL.` 166 → **158**,
  `GlInterop.` 1 → **2** (`currentTarget` dans `ViewPass`, comme dementia) ; `GlInterop.` 0 aux éditeurs.
- **Non vérifié** : la sélection d'un objet en vue fil de fer (`EnginePostProcess` sur une passe suspendue : aucun objet sur la
  carte de démarrage ; la suspension est couverte par `ViewPassTest`) ; le dialogue de rendu (pas cliqué) ; Vulkan.
- **Après relecture (2026-12-04)** : ege `dca583d` (un programme de fil de fer qui a un autre set que le 2 est refusé à la
  construction, signalé une fois, jamais dessiné : avant, `PassRules` levait à chaque dessin), `81feb9b` (le test relit caméra,
  projection en [0, 1] et transformée de chaque tronçon), `deb4402` ; dementia `83000cd7` ; eMapFactory `565ef56`, ZeroK `6c3e22d`
  (le dialogue de rendu ne recharge plus le sol qu'une fois, avec le nouveau mode ; pas cliqué).
- **Une seule passe de vue** : `ege.render.ViewPass` est maintenant celle d'ege, de dementia et des deux éditeurs (dementia a perdu
  sa copie). Elle reprend tout ce que dementia avait : couleur d'effacement, `offScreen`, `handToFacade`, `afterPass`,
  `clearFacadeView`, `open(rect, clear)`, `suspend`. Ses règles : l'effacement ne vaut que pour la première passe, une passe
  reprise après `suspend()` charge ce qui est là ; `suspend()` lève sur une vue hors écran qui résout (échantillons en
  `DONT_CARE`) ; à la fermeture d'une passe où l'API a dessiné, la façade reçoit `blendFuncAuto` + `updateAllFlags` (0 px aux
  éditeurs). Le seul `GlInterop.currentTarget` hors gale est dans cette classe.
- **Cliquets, final** : ege `OpenGL.` **166** (les 8 usages de la passe de dementia y sont venus), `GlInterop.` **2** ; dementia
  `OpenGL.` 165 → **157**, `GlInterop.` 1 → **0** ; éditeurs 2 / 0. Total `GlInterop.` : 2, comme avant le pilote 4. 6 scènes à
  0 px ; éditeurs aux 4 vues à 0 px contre les captures du pilote, aucune erreur GL.
- **Choix ouvert** : les objets posés restent pleins en WIREFRAME (recommandé : ils se lisent mieux) ; les tracer en lignes
  blanches éclairées par un renderer de lignes dans `EngineRender` coûterait ½ à 1 jour, aux couleurs de leur palette 1 à 2 jours.

**Ce que R4 doit savoir après le pilote 4** : (1) **Pas de passe de vue dans gale** : dementia et ege ont chacun leur
`ViewPass` (même schéma) ; une passe « sur la cible de la façade » dans `gale.render` retirerait les deux `currentTarget`.
(2) **`ResourceVirtualArrayObject` n'a pas de description de dessin** : flux et tampon d'indices, mais un compte de sommets
qui peut annoncer la donnée suivante avant son envoi (d'où le minimum sur la taille des tampons) et aucun `VertexLayout` ; un
`drawInfo()` (tampons, compte, indexé ou non) servirait chaque composant migré. (3) **Les programmes hérités repris par l'API**
demandent chacun leurs `UniformRef` et les lumières écrites à la main : un bloc de lumières partagé (ou `terrainFlat` passé en
natif sur `gale:view_scene.glsl`) éviterait de recopier `LightRender`. (4) **La projection est convertie à chaque dessin** : quand
la vue quittera la façade, la caméra devra donner une projection [0, 1]. (5) Les modes `LINE_LOOP`, `QUAD`, `QUAD_STRIP` et `POLYGON`
de la façade n'ont pas de `Topology` : le fil de fer les ignore avec un avertissement.

## 9. Questions

> **Tranché le 2026-12-02 : les cinq recommandations sont retenues** (façade gardée à côté, set 2 par dessin,
> profondeur [0, 1] dessin par dessin, `spirv-cross` outil de construction sans fichiers générés commités, appelant
> sur l'encodeur avant ses shaders en GL). R2.1 démarre.

| # | Question | Recommandation |
|---|---|---|
| Q1 | La façade : réécrite par-dessus l'API (plan, lot R2) ou gardée à côté, amincie, sur le backend GL ? | **À côté** (§4) : la réécrire revient à émuler GL sur un modèle Vulkan émulé par GL, pour la seule raison de la faire tourner sous Vulkan, ce que la décision écarte. |
| Q2 | Ajouter le set 2 (bloc par dessin dans l'anneau) à la convention « set 0 / set 1 / push » ? | **Oui** : 8 lumières par entité ou par chunk = 640 o > 128 o de push ; c'est aussi le bloc où `-R` range les uniforms hérités. |
| Q3 | La profondeur [0, 1] : un commit global (plan, R3) ou par dessin ? | **Par dessin** (§4, §7) : même profondeur fenêtre, chaque appelant bascule en migrant, aucun commit multi-dépôts. |
| Q4 | `spirv-cross` : outil système exigé au build (sorties non commises) ou sorties générées commises ? | **Outil système** (`pacman -S spirv-cross`, comme `glslc`), sorties dans `target/`, tant qu'un seul poste construit le jeu. |
| Q5 | Laisser un appelant passer à l'encodeur avant de porter ses shaders (dialecte hérité, GL seulement) ? | **Oui** : les lots de R4 rapetissent (le dessin d'abord, les shaders ensuite) ; Vulkan attend de toute façon la fin de R4, et `-R` sert de secours. |
