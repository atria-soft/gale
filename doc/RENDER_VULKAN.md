# Lot R6 : le backend Vulkan de gale

Date : 2026-12-03. **Validé le 2026-12-04** (§11 : les recommandations retenues, V4 et V11 précisés par l'utilisateur). Document de conception, comme `RENDER_API.md` pour R2. Il
prolonge `RENDER_BACKENDS.md` (le plan ; décisions D1-D7 du 2026-12-02 : `gale-vk` en FFM dès le départ, `gale-gl` en LWJGL
tant qu'il sert, fenêtre du jeu en SDL3 par FFM, éditeurs en AWT + GL tant que Vulkan n'est pas validé dans AWT) et
`RENDER_API.md` (l'API, ses conventions, les faits de R2 et du pilote 1 de R4) : ce qui y est décidé n'est pas rediscuté. Les
questions à trancher sont en §11 (V1-V11), ce qu'il faut installer en §12.

## 0. En bref

- **`render.vk`, un paquet de gale** (R5 en fera `gale-vk`) : **FFM seul, aucun LWJGL** (le cliquet `RenderApiLwjglRatchetTest`
  couvre déjà tout `render` sauf `render.gl`), aucune dépendance Maven nouvelle. Fournisseur `vulkan` trouvé par `ServiceLoader`,
  de priorité **200** depuis R6bis (2026-12-13), au-dessus de `gl` (100) : Vulkan est le défaut, OpenGL le repli automatique.
- **Liaisons générées par un outil à nous**, `VkBindgen`, depuis `vk.xml` (le registre officiel, paquet `vulkan-headers`), pour
  une liste commise : ≈ 105 fonctions, ≈ 107 structures (≈ 880 membres). Sortie **commise** (≈ 6-8 k lignes, au style du dépôt),
  régénérée à la main. Sonde : la disposition calculée depuis `vk.xml` égale celle de gcc pour les 108 structures et 884 membres mesurés. jextract
  reste l'alternative (V1).
- **Vulkan 1.3 exigé** : rendu dynamique, *synchronization2*, sémaphore *timeline*, états dynamiques étendus. Une seule extension
  de périphérique exigée : `VK_KHR_swapchain`, quand il y a une surface.
- **Mémoire** : un allocateur Java par blocs à la place de VMA, l'anneau de frame de GL (`RingAllocator`) repris tel quel, un
  anneau de staging ; destruction réglée par la timeline, deux frames en vol.
- **Frames** : deux command buffers par frame (envois, puis passes) soumis ensemble ; une timeline dont la valeur est le numéro
  de frame ; la fenêtre est une image MSAA 4 à nous, résolue dans l'image de la swapchain acquise **à la fermeture** de la frame.
  Sans fenêtre (headless) : la même image, sans swapchain, relue pour les captures.
- **Fenêtre** : `VulkanSurface` côté `window` ; `HeadlessWindow` montre Vulkan (hors écran) ; une **fenêtre SDL3 minimale**
  (surface, boucle, taille, fermeture) dans R6, les entrées et la bascule du jeu en S1 (V5).
- **Vérifications sans GPU ni serveur X** : lavapipe forcé par `VK_DRIVER_FILES` (le pilote NVIDIA n'est même pas chargé) ; la
  grille d'`apicheck` en mode API sous Vulkan comparée à la même sous GL.
- **R6 ne peut pas passer les images de référence avant la fin de R4** : sous Vulkan la façade lève et aucun shader hérité ne se
  charge. R6 se termine sur `vk-device-check`, `apicheck` et la swapchain ; les images et la partie complète (R6.10) attendent
  R4 et S1, et ouvrent R6bis.

## 1. Les liaisons FFM

### 1.1 Le sous-ensemble

Ce que le backend appelle, compté sur `vk.xml` 1.4.363 (la liste fait foi dans `tools/vk-subset.txt`, créé en R6.1) :

| Groupe | Fonctions |
|---|---|
| chargeur, instance (15) | `vkGetInstanceProcAddr`, `vkEnumerateInstanceVersion`, `vkEnumerateInstanceExtensionProperties`, `vkEnumerateInstanceLayerProperties`, `vkCreateInstance`, `vkDestroyInstance`, `vkEnumeratePhysicalDevices`, `vkGetPhysicalDevice{Properties2, Features2, MemoryProperties2, QueueFamilyProperties2, FormatProperties2}`, `vkEnumerateDeviceExtensionProperties`, `vkCreateDevice`, `vkGetDeviceProcAddr` |
| débogage (5) | `vkCreate/DestroyDebugUtilsMessengerEXT`, `vkSetDebugUtilsObjectNameEXT`, `vkCmdBegin/EndDebugUtilsLabelEXT` |
| surface, swapchain (10) | `vkDestroySurfaceKHR`, `vkGetPhysicalDeviceSurface{SupportKHR, CapabilitiesKHR, FormatsKHR, PresentModesKHR}`, `vkCreate/DestroySwapchainKHR`, `vkGetSwapchainImagesKHR`, `vkAcquireNextImageKHR`, `vkQueuePresentKHR` |
| périphérique, file (5) | `vkDestroyDevice`, `vkGetDeviceQueue2`, `vkDeviceWaitIdle`, `vkQueueSubmit2`, `vkQueueWaitIdle` |
| mémoire (8) | `vkAllocateMemory`, `vkFreeMemory`, `vkMapMemory`, `vkUnmapMemory`, `vkBindBufferMemory`, `vkBindImageMemory`, `vkGetBufferMemoryRequirements`, `vkGetImageMemoryRequirements` |
| objets (10) | `vkCreate/Destroy{Buffer, Image, ImageView, Sampler, ShaderModule}` |
| dispositions, pipelines (9) | `vkCreate/Destroy{DescriptorSetLayout, PipelineLayout}`, `vkCreateGraphicsPipelines`, `vkDestroyPipeline`, `vkCreate/DestroyPipelineCache`, `vkGetPipelineCacheData` |
| descripteurs (6) | `vkCreate/DestroyDescriptorPool`, `vkResetDescriptorPool`, `vkAllocateDescriptorSets`, `vkFreeDescriptorSets`, `vkUpdateDescriptorSets` |
| synchro (4) | `vkCreate/DestroySemaphore`, `vkWaitSemaphores`, `vkGetSemaphoreCounterValue` (aucune *fence*) |
| command buffers (6) | `vkCreate/DestroyCommandPool`, `vkResetCommandPool`, `vkAllocateCommandBuffers`, `vkBegin/EndCommandBuffer` |
| enregistrement (27) | `vkCmdPipelineBarrier2`, `vkCmdBegin/EndRendering`, `vkCmdBind{Pipeline, VertexBuffers, IndexBuffer, DescriptorSets}`, `vkCmdPushConstants`, `vkCmdSet{Viewport, Scissor, BlendConstants, DepthBias, DepthBiasEnable, LineWidth, CullMode, FrontFace, DepthTestEnable, DepthWriteEnable, DepthCompareOp}`, `vkCmdClearAttachments`, `vkCmdDraw`, `vkCmdDrawIndexed`, `vkCmdCopy{Buffer, BufferToImage, ImageToBuffer, Image}`, `vkCmdBlitImage` |

Les structures suivent : ≈ 107 structures et unions, ≈ 880 membres (les plus grosses : `VkPhysicalDeviceLimits` 106 membres et
504 o, `VkPhysicalDeviceFeatures` 55, `VkPhysicalDeviceVulkan12Properties` 54, `VkPhysicalDeviceVulkan12Features` 49). Aucune
n'est passée par valeur à une fonction (tout passe par pointeur) ; deux unions, toujours membres (`VkClearValue`,
`VkClearColorValue`).

### 1.2 Générées, et par quoi

| | **Générateur maison sur `vk.xml`** (recommandé) | jextract (plan §6) | Écrites à la main |
|---|---|---|---|
| Outil | `vulkan-headers` (paquet) et `cc`, à la régénération seulement | jextract, **pas de paquet Arch** : binaire de jdk.java.net ou construction (gradle + libclang, §12) ; `vulkan-headers` | aucun pour écrire ; `vulkan-headers` + `cc` pour vérifier |
| Taille commise (estimée) | ≈ 6-8 k lignes | ≈ 35-50 k lignes (≈ 40 lignes par membre : disposition, décalage, lecteur, écrivain, chacun avec sa javadoc, d'après ses gabarits) | ≈ 3-4 k lignes |
| Dispositions | calculées (règles C naturelles) **et comparées à gcc à chaque génération** ; sonde : 0 écart | celles de clang, par construction | 880 membres saisis, même contre-vérification nécessaire |
| Style | celui du dépôt (tabulations, `final`, pas de `var`) ; constantes `static final int` | le sien (constantes en méthodes : `VK_FORMAT_R8G8B8A8_UNORM()`) ; paquet à exclure des conventions | celui du dépôt |
| `sType` | posé par `allocate` (`vk.xml` donne la valeur de chaque structure) | à poser à chaque structure | à poser |
| JDK | aucune contrainte | `master` vise le dernier JDK : son code peut appeler une API absente de Java 25, cible du dépôt | aucune |
| Coût de départ | l'outil (≈ 600 lignes : registre, disposition, émission) et ses tests | l'installation | la saisie, puis chaque ajout |

`vk.xml` est fait pour cela : LWJGL, ash (Rust) et vulkano s'en servent. La sonde (§1.8) a calculé depuis lui seul la disposition
des 108 structures d'une première liste et l'a comparée à `offsetof`/`sizeof` de gcc sur les en-têtes 1.4.363 : 108 tailles et alignements,
884 décalages, 0 écart. Le générateur lit le registre par le DOM du JDK (`javax.xml`) : son contenu mixte (`const <type>char</type>*
<name>pName</name>`) ne se lit pas bien par jackson. C'est un écart à la règle « le XML passe par jackson » du dépôt (V1).

### 1.3 Où vit le code

- **Générateur** : `VkBindgen`, dans les **sources de test** (`src/test/org/atriasoft/gale/render/vk/gen`) : il n'entre pas dans le
  jar. `tools/vk-bindings.sh` le lance (`java -Xmx256m`, classpath de test) sur `/usr/share/vulkan/registry/vk.xml` et
  `tools/vk-subset.txt` (fonctions, structures, énumérations voulues), écrit le programme C de contre-vérification, le compile
  (`cc -I/usr/include`), compare, puis écrit les sources. Un écart arrête tout.
- **Sortie commise**, paquet `org.atriasoft.gale.render.vk.ffi` : `Vk` (constantes des énumérations et drapeaux de la liste, noms
  des `VkResult`, versions), `VkGlobalFunctions`, `VkInstanceFunctions`, `VkDeviceFunctions` (tables de fonctions), une classe par
  structure. En tête de chaque fichier : « généré par `tools/vk-bindings.sh` depuis `vk.xml` 1.4.363 (`VkBindgen` n), ne pas
  modifier ».
- **Pourquoi commise** (V2) : gale doit se construire et s'installer sans `vulkan-headers` (règle de R2.2 :
  `init-maven-repo.sh` passe sur une machine sans outils). Les sorties de shaders suivent leurs sources à chaque build ; les
  liaisons ne changent que si la liste change ou si l'on monte de version d'en-têtes, exprès.
- **Fraîcheur** : `VkBindingsFreshTest` (`mvn test`, sans outil) compare l'empreinte de `vk-subset.txt` et de `VkBindgen.VERSION`
  à celle écrite dans `Vk` : une fonction ajoutée à la liste sans régénérer échoue, avec la commande à lancer (comme le `.chain` de
  `ShaderBuild`).

### 1.4 Chargement des fonctions

- `SymbolLookup.libraryLookup("libvulkan.so.1", arena)` (jamais `libvulkan.so`, lien de développement absent du *Steam Linux
  Runtime* ; `vulkan-1.dll` sous Windows ; MoltenVK plus tard). **Un seul symbole** est cherché : `vkGetInstanceProcAddr`.
- Fonctions globales par `vkGetInstanceProcAddr(NULL, nom)`, d'instance par `vkGetInstanceProcAddr(instance, nom)`, de
  périphérique par `vkGetDeviceProcAddr(device, nom)` : appel direct du pilote, sans le trampoline du chargeur.
- Les tables générées tiennent un `MethodHandle` par fonction et une méthode typée. Une fonction exigée absente :
  `RenderException` qui la nomme ; une fonction d'extension (débogage) absente : poignée nulle, fonctionnalité coupée.
- `Linker.Option.critical(false)` pour les `vkCmd*` (courtes, jamais bloquantes) **seulement sans messager de débogage** : une
  couche de validation peut rappeler notre callback pendant l'appel, et un appel critique interdit ce rappel. Deux jeux de poignées,
  choisis à la création du périphérique.
- Coût : une poignée non constante n'est pas *inlinée* par le JIT. Mesuré en R6.5 (coût d'un dessin) ; repli si besoin : poignées
  `static final` sur les symboles exportés par le chargeur pour les `vkCmd*` chauds.
- Poignées Vulkan : *dispatchables* (`VkInstance`, `VkDevice`, `VkQueue`, `VkCommandBuffer`) en `MemorySegment`, les autres en
  `long` (`vk.xml` dit lesquelles).

### 1.5 Structures, chaînes `pNext`, mémoire temporaire

```java
/** VkImageCreateInfo (generated): layout, offsets, sType set by allocate. */
public final class VkImageCreateInfo {
	public static final long SIZE = 88;
	public static final long ALIGN = 8;
	public static MemorySegment allocate(final SegmentAllocator allocator) { /* zeroed, sType = IMAGE_CREATE_INFO */ }
	public static void format(final MemorySegment struct, final int value) { /* ... */ }
	public static int format(final MemorySegment struct) { /* ... */ }
	// one getter and one setter per member; arrays: allocateArray(allocator, count), at(array, index)
}
```

- **`VkScratch`** : un allocateur à pointeur sur un segment natif de 256 Ko, fil de rendu seul ; `try (VkScratch.Mark mark =
  scratch.mark())` le remet à la marque. Toute création et tout enregistrement y prennent leurs structures : aucun `malloc` par
  appel. La mémoire durable (mémoire mappée, callback) vit dans l'`Arena.ofShared()` du périphérique.
- **Chaînes** : `Vk.chain(premier, suivant…)` écrit les `pNext` (décalage 8 dans toute structure chaînable). Lectures chaînées :
  `Properties2` + `Vulkan12Properties` (modes de résolution de profondeur) ; `MemoryProperties2` + `MemoryBudgetPropertiesEXT` ;
  `Features2` + 12 + 13.
- Chaînes de caractères en UTF-8 (`allocateFrom`).

### 1.6 Erreurs

| `VkResult` | Traitement |
|---|---|
| `VK_SUCCESS` | — |
| `VK_SUBOPTIMAL_KHR`, `VK_ERROR_OUT_OF_DATE_KHR` | swapchain refaite (§5) |
| `VK_TIMEOUT` (attentes) | attente reprise par pas d'1 s ; `DeviceLostException` après 10 s (comme `FrameFences`) |
| `VK_ERROR_DEVICE_LOST` | `DeviceLostException` : l'application s'arrête, sans reprise (R2.6) |
| `VK_ERROR_OUT_OF_{DEVICE,HOST}_MEMORY` | l'allocateur rend ses blocs vides et réessaie une fois, puis `RenderException` avec label, taille et budget du tas |
| autre | `RenderException(label, "vkCreateImage: VK_ERROR_FORMAT_NOT_SUPPORTED")` (noms tirés de `vk.xml`) |

Les messages de validation arrivent par un *upcall* (`Linker.upcallStub`) sur le fil de l'appel fautif : ils sont journalisés
(SLF4J, par sévérité) avec la pile Java, qui nomme l'appel de l'API qui les a causés. Le callback attrape tout (une exception qui
sort d'un *upcall* tue la JVM). Un compteur d'erreurs ; `-Dgale.vk.validationFatal=true` (les vérifications) fait lever l'appel
fautif à son retour.

### 1.7 Cliquets

- `RenderApiLwjglRatchetTest` couvre déjà `render.vk` (tout `render` hors `render.gl`, sources et classes) : rien à ajouter.
- Nouveau `BackendSeamRatchetTest` : `render.vk` et `window.sdl` ne nomment ni `render.gl` ni `org.lwjgl`, `render.gl` ne nomme
  pas `render.vk` : le découpage de R5 reste mécanique.

### 1.8 Sondes (2026-12-03, sur ce poste, jetées ensuite)

- **FFM vers le chargeur** (Java 27, `-Xmx64m`, `VK_DRIVER_FILES` vers un fichier absent : aucun pilote chargé) :
  `vkGetInstanceProcAddr` trouvé dans `libvulkan.so.1`, `vkEnumerateInstanceVersion` = 1.4.363 ; extensions d'instance du
  chargeur seul : `VK_EXT_debug_report`, `VK_EXT_debug_utils`, `VK_KHR_portability_enumeration`, `VK_LUNARG_direct_driver_loading`
  (les *debug utils* sont là sans couche de validation) ; `vkCreateInstance` (structures écrites à la main) rend
  `VK_ERROR_INCOMPATIBLE_DRIVER`, attendu sans pilote.
- **SDL3 3.4.20 par FFM** : `SDL_Init(VIDEO)` avec `SDL_VIDEO_DRIVER=offscreen` réussit **sans serveur X** ;
  `SDL_Vulkan_GetInstanceExtensions` rend `VK_KHR_surface` seul : SDL n'ajoute `VK_EXT_headless_surface` que si un pilote l'offre
  (source de SDL 3.4) ; à vérifier avec lavapipe en R6.1.
- **Dispositions** : `vulkan-headers` n'est pas installé ; les en-têtes et `vk.xml` 1.4.363 ont été pris dans l'archive de la
  version `v1.4.363` de `KhronosGroup/Vulkan-Headers` (GitHub), dans le dossier de travail. Un script de 100 lignes a calculé depuis
  `vk.xml` seul la disposition des 108 structures d'une première liste (109 fonctions) ; gcc sur les en-têtes de la même version
  donne les mêmes 108 tailles et alignements et les mêmes 884 décalages.

## 2. Module, fournisseur, choix et repli

- **Maintenant** : `org.atriasoft.gale.render.vk` (+ `.ffi`) et `org.atriasoft.gale.window.sdl` dans gale (D4). **R5** : `gale-vk`
  = `render.vk` ; `window.sdl` reste dans gale (aucune dépendance Maven, `libSDL3` n'est chargée que si on la choisit), ou va dans
  son module si l'empaquetage des natifs (S4) le demande.
- **Lancement** : `--enable-native-access=ALL-UNNAMED` (déjà dans les scripts) ; les jars exécutables portent
  `Enable-Native-Access: ALL-UNNAMED` dans leur manifeste (Java 22+), sinon Java 25 avertit et un JDK futur refusera.
- **Fournisseur** : `render.vk.VkBackendProvider`, nom `vulkan`, `RenderApi.VULKAN`, priorité **50** jusqu'à R6bis (`gl`, 100,
  était le défaut), **200** depuis R6bis (2026-12-13). Enregistré dans `META-INF/services` dès R6.3, premier lot qui dessine une frame (§4 de
  `RENDER_API.md`, garde-fou 1).
- **Choix** : les règles de `Backends` ne changent pas, deux ajouts :
  1. `WindowBackendProvider.defaultFor(RenderApi)` (par défaut `supports`) : `headless` montre Vulkan mais n'est jamais choisi par
     défaut pour lui (`-Dgale.window=headless` explicite) ; il reste le défaut du backend null.
  2. **Le repli de R6bis, avant d'ouvrir la fenêtre** (une autre API voulant une autre surface, note de R2.7) :
     `RenderBackendProvider.unavailable()` (par défaut `null`) rend la raison d'un backend inutilisable. Celle de Vulkan crée une
     instance à elle, choisit le GPU avec les exigences du §3 hors présentation (aucune surface n'existe encore), puis la détruit ;
     `create` refait une instance avec les extensions de la surface et vérifie la présentation, dont l'échec arrête l'application
     (ci-dessous). **Sans `-Dgale.backend`** : le backend de
     plus haute priorité qui dessine et qui est disponible ; un refus est journalisé une fois (« Vulkan indisponible : aucun
     périphérique Vulkan 1.3 (…) ; OpenGL à la place »). **Avec `-Dgale.backend=vulkan`** : pas de repli, `GaleStartException` avec
     la raison (on l'a demandé).
- Une fenêtre ouverte dont le périphérique échoue (swapchain refusée, périphérique perdu au départ) arrête l'application
  (`stop(1)`, règle de R2.7) : pas de repli en cours de route.
- **Faits de R6bis (2026-12-13)** : `PRIORITY = 200`. Le défaut ne tombe **jamais sur un périphérique logiciel quand OpenGL peut servir** :
  `RenderBackendProvider.unsuitableByDefault()` (nouveau, `null` par défaut) est interrogé par le choix par défaut après la sonde ;
  celui de Vulkan dit pourquoi quand le périphérique que le choix prendrait est de type CPU ou porte un nom de rastériseur logiciel de Mesa
  (`RenderReport.isSoftware`, la règle de `RenderReport.software()`), sauf `-Dgale.vk.device=…` (un périphérique demandé est voulu) ; Vulkan
  est alors mis de côté avec **une** ligne `WARN` et repris tel quel quand aucun backend en dessous ne peut tourner. Nommé
  (`-Dgale.backend=vulkan`), il ne change pas : lavapipe reste accepté (tous les scripts de contrôle en dépendent). Couplage avec la fenêtre :
  la fenêtre `awt` imposée ou préférée fait prendre `gl` ; `vulkan` + `awt` nommés reste refusé ; une fenêtre `sdl` préférée qui échoue à
  l'ouverture donne `gl` + `awt` avec une ligne (`Selection.fallbackBackend()`), jamais Vulkan dans AWT (`RUNTIME.md`, « Choice and fallback »).
- **Corrections de la revue de R6bis (2026-12-13)** : (1) la fenêtre prise **par défaut** (ni `-Dgale.window` ni préférence : les exemples
  d'ewol et d'ege, le Showcase) a aussi son repli : `sdl` qui passe la sonde puis échoue à l'ouverture donne `gl` + `awt` (une ligne
  `WARN`), pas un arrêt ; (2) la sonde choisit le périphérique **sans surface**, `create` parmi ceux qui présentent à la surface : un
  vrai GPU qui ne présente pas à la fenêtre avec lavapipe qui le peut arrête le démarrage (`VkBackendProvider.presentationReason`, message
  qui nomme `-Dgale.backend=gl`) au lieu de prendre lavapipe en silence, sauf backend ou périphérique nommé ; (3) un plantage natif
  dans la sonde (`libvulkan*`, `libvk_*`) laisse un marqueur sans backend : `HsErrSummary.advice` conseille quand même OpenGL ;
  (4) Vulkan seul sur lavapipe avec `-Dgale.window=headless` est pris sans `WARN` ; (5) la sonde et `create` font **deux instances** par
  démarrage, non partagées (les extensions de surface changent l'instance, les périphériques physiques sont liés à elle) : coût
  documenté dans `RUNTIME.md`, pas de cache.
- Dès R6bis, une application qui doit rester en GL (les éditeurs : AWT et façade) pose son défaut avant `Gale.run`
  (`gale.backend=gl` si la propriété est absente).

## 3. Instance et périphérique

### 3.1 Instance et débogage

- `apiVersion` 1.3 ; extensions : celles de la surface (`VulkanSurface.instanceExtensions()`, données par SDL) et
  `VK_EXT_debug_utils` quand le chargeur l'offre (toujours, d'après la sonde).
- **`-Dgale.debug=true`** (V7, propriété neutre ; `gale.glDebug` en reste l'alias, lu par `DebugSetting`) : couche `VK_LAYER_KHRONOS_validation`
  (absente : un avertissement qui nomme le paquet `vulkan-validation-layers`), messager, noms d'objets. La validation de
  synchronisation (plus lente) se règle hors du code, par les réglages de la couche (`VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true` ou
  un `vk_layer_settings.txt`) : les vérifications la posent, aucune extension `VK_EXT_layer_settings` à lier. Hors
  debug : aucune couche ; les étiquettes de groupes partent quand même (RenderDoc les lit, elles ne coûtent presque rien).

### 3.2 Exigences

| Exigé (sinon le GPU est écarté, avec la raison) | Pour |
|---|---|
| `apiVersion` ≥ 1.3 | rendu dynamique, *synchronization2* et états dynamiques étendus sont dans le cœur |
| `dynamicRendering`, `synchronization2` (`Vulkan13Features`), `timelineSemaphore` (`Vulkan12Features`) | passes sans `VkRenderPass`, barrières, frames (§5) |
| une famille de files `GRAPHICS` (qui présente à la surface s'il y en a une) | une seule file pour tout |
| `VK_KHR_swapchain` (avec une surface) | présentation |
| RGBA8 et BGRA8 échantillonnables, attachables et *blittables* ; un format de profondeur parmi D24 et D32F | textures de gale, mips |
| `shaderSampledImageArrayDynamicIndexing` | `in_shadowMap[cascade]` (note de R2.2) : sans lui le SPIR-V est invalide ; l'exiger rend inutile le déroulement en `switch` envisagé là (bureau et lavapipe l'ont, à vérifier en R6.1) |
| limites que la spécification garantit (push 128 o, 4 sets, 16 samplers par étage, 8 blocs dynamiques, bloc de 16 Ko) | vérifiées quand même, message clair |

| Optionnel, activé s'il est là | Capacité ou effet |
|---|---|
| `fillModeNonSolid` | `wireframe` |
| `wideLines` | `wideLines` (et l'état dynamique de largeur de ligne) |
| `depthBiasClamp` | `depthBiasClamp` |
| `samplerAnisotropy` | `maxAnisotropy` (16 au plus) |
| `VK_EXT_memory_budget` | budget journalisé |
| `VK_EXT_extended_dynamic_state` et `extendedDynamicState` (`VkPhysicalDeviceExtendedDynamicStateFeaturesEXT`) | aucune capacité : contournement du plantage de Mesa RADV 26.3.0 et 26.3.1 (voir ci-dessous) |
| `maxVertexOutputComponents` | `lampPalette` en demandait 104 ; depuis la revue de R4.5c, 48 (12 emplacements), sous les 64 garantis. **Gale ne le vérifie pas** (ni à la création du pipeline ni au choix du GPU) : `ShaderResourcesTest` de dementia est le garde |

**Contournement de Mesa RADV 26.3.0 et 26.3.1** (issue Mesa 16948, corrigée en amont par 108edde0, publiée dans Mesa 26.3.2). RADV compile un fragment shader qui écrit `gl_FragDepth` avec un épilogue de pixel shader séparé quand le test de profondeur est dynamique ; or chaque pipeline de gale-vk déclare `VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE` (`VkStates`, cœur 1.3). RADV 26.3.1 ne crée le cache d'épilogues du périphérique (`device->ps_epilogs`) que si certaines fonctionnalités sont activées, dont `extendedDynamicState`, et le *runtime* de Mesa ne la lit que dans la structure de l'extension EXT, jamais dans celle du 1.3 : gale n'active que les structures 1.2 et 1.3, le cache est nul, et le premier dessin d'un shader qui écrit la profondeur (le brouillard de dementia, `fogComposite.frag`) plante dans `radv_shader_part_cache_get`. Donc, quand le périphérique offre `VK_EXT_extended_dynamic_state` et déclare la fonctionnalité (lue dans la chaîne de `vkGetPhysicalDeviceFeatures2`, `GpuFeature.EXTENDED_DYNAMIC_STATE`), `VulkanDevice` active l'extension et chaîne `VkPhysicalDeviceExtendedDynamicStateFeaturesEXT` avec `extendedDynamicState = VK_TRUE` (`VulkanDevice.needsExtendedDynamicState`, testé sans GPU par `VulkanDeviceExtendedDynamicStateTest`) ; le choix est journalisé en DEBUG. Reste optionnel : un périphérique sans elle n'est pas écarté. À retirer quand Mesa 26.3.1 ne se rencontre plus (SteamOS embarque son propre Mesa).
Depuis le 2026-12-13, le journal le dit à INFO et WARN (doc/RUNTIME.md, « Diagnostics ») : la seconde ligne `Render: vulkan` liste
`workarounds mesa-16948` quand l'extension est activée sur RADV (sur un autre pilote elle n'est que l'extension, déjà dans les lignes `optional features` et `extensions`, pas un contournement), et la table `RenderAdvice.KNOWN_ISSUES` (première entrée : RADV de Mesa 26.3.0 et
26.3.1) donne une ligne `Advice:` qui dit si le contournement est actif et conseille Mesa 26.3.2 ; sans lui, elle annonce le plantage et
propose le backend OpenGL. Les attentes de `VulkanDevice.awaitTimeline`, `vkAcquireNextImageKHR` et `vkQueuePresentKHR`, la création des
pipelines (`VkPipelines`) et les swapchains refaites sont comptées par `FramePerf` (lignes `Perf:` et `Hitch:`).

### 3.3 Choix du GPU

- **`-Dgale.vk.device=`** : un index (`0`), un type (`discrete`, `integrated`, `virtual`, `cpu`) ou un bout du nom, sans casse
  (`llvmpipe`, `nvidia`). Défaut : discret > intégré > virtuel > CPU, puis le plus grand tas `DEVICE_LOCAL`. Un GPU demandé qui ne
  remplit pas les exigences est refusé, le message liste chaque GPU avec sa raison ; jamais un autre à sa place.
- Le choix est **pur** (descriptions → choix et raisons), testé sur des descriptions factices.
- **Vérifications** (V6) : `VK_DRIVER_FILES=<json de lavapipe>` (l'ICD NVIDIA n'est pas chargé du tout) et
  `-Dgale.vk.device=cpu` ; le contrôle refuse un GPU qui n'est pas de type CPU, sauf `GALE_VK_ALLOW_GPU=1`. lavapipe rastérise
  avec le code de llvmpipe : mêmes règles que les vérifications GL, d'où des écarts GL/Vulkan attendus faibles.

### 3.4 Les capacités

| Champ de `DeviceCapabilities` | Vulkan |
|---|---|
| `backend`, `apiVersion`, `deviceName` | `"vulkan"`, version du périphérique et du pilote, `deviceName` |
| `framesInFlight` | 2 |
| `maxTextureSize`, `maxSamples` | `maxImageDimension2D` ; plus grand bit commun à `framebufferColorSampleCounts` et `…DepthSampleCounts` (lavapipe : 8, vu en R6.1) |
| `maxPushConstantBytes` | **128**, même si le GPU en a plus : c'est la plage déclarée par toutes les dispositions (décision de R2.1) |
| `maxUniformBlockBytes`, `uniformOffsetAlignment` | `maxUniformBufferRange` (borné à 64 Ko), `minUniformBufferOffsetAlignment` |
| `maxSamplersPerStage` | min(16, `maxPerStageDescriptorSamplers`, `…SampledImages`) |
| `wireframe`, `wideLines`, `depthBiasClamp`, `maxAnisotropy` | les fonctionnalités optionnelles ci-dessus |
| `colorTargetFormats`, `depthFormats` | les formats de l'API dont le `VkFormat` a les bits voulus en tuilage optimal ; **`DEPTH24` toujours annoncé** : `X8_D24_UNORM_PACK32` s'il existe, sinon `D32_SFLOAT`, journalisé une fois (V8) |
| `depthResolves` | `ANY` (fait en `SAMPLE_ZERO`) et `SAMPLE_ZERO`, plus `MIN`/`MAX` selon `supportedDepthResolveModes` |

## 4. Mémoire

### 4.1 Types et tas

| Usage | Exigé | Préféré |
|---|---|---|
| ressources du GPU (buffers `STATIC`/`DYNAMIC`, textures, cibles) | `DEVICE_LOCAL` (à défaut, n'importe lequel : lavapipe n'a qu'un tas) | — |
| anneau de la frame (sommets, index, blocs) | `HOST_VISIBLE` + `HOST_COHERENT` | + `DEVICE_LOCAL` (BAR, ReBAR) tant que le tas a la place (sans ReBAR il fait 256 Mo) ; au-delà, mémoire hôte |
| staging | `HOST_VISIBLE` + `HOST_COHERENT` | sans `DEVICE_LOCAL` |
| relecture | `HOST_VISIBLE` + `HOST_COHERENT` | + `HOST_CACHED` |

Seule de la mémoire cohérente est mappée (la spécification en garantit un type) : ni *flush* ni *invalidate* (ni leurs fonctions
dans la liste).

### 4.2 Sous-allocation (à la place de VMA)

- Des **pools par (type de mémoire, linéaire ou optimal)** : buffers et images ne partagent jamais un bloc, la
  `bufferImageGranularity` ne joue plus.
- Blocs de 64 Mo (mémoire du GPU) ou 16 Mo (hôte), bornés au huitième du tas ; un bloc hôte est mappé une fois, à sa création.
- Dans un bloc : plages libres rangées par décalage (`TreeMap`) et index par taille (meilleur ajustement), alignement par
  bourrage, fusion des voisines à la libération. Une demande de plus d'un demi-bloc a sa propre `VkDeviceMemory`.
- Un bloc vide de réserve par pool, les autres rendus au `beginFrame` suivant.
- Le cœur (`BlockAllocator`) est **pur**, testé sans Vulkan ; `VkMemory` l'enveloppe (allocation, mappage, libération).
- **Budget** : octets par tas ; avec `VK_EXT_memory_budget`, un avertissement au-delà de 90 % ; plus de mémoire : réserves
  rendues, un nouvel essai, puis `RenderException`. Pas d'éviction.

### 4.3 L'anneau de la frame

Le même que GL : `RingAllocator` (pur, **déménagé de `render.gl` vers `render`**, public comme `FrameRules`) sur un `VkBuffer`
`VERTEX | INDEX | UNIFORM` mappé en permanence ; une région de 4 Mo par frame en vol ; alignement 16 (sommets, index) ou
`minUniformBufferOffsetAlignment` (blocs) ; croissance par doublement jusqu'à 256 Mo, puis `RenderException`, jamais de coupe
silencieuse ; l'ancien buffer part deux frames plus tard, son `Arena.ofShared()` fermée avec lui (une tranche périmée lève).

### 4.4 Envois

- **Dans une frame** : tranche d'un **anneau de staging** (second `RingAllocator`, `TRANSFER_SRC`, 8 Mo par frame), copie
  enregistrée dans le command buffer **d'envois** de la frame, soumis avant celui des passes. La règle d'upload de §2.2 de
  `RENDER_API.md` (un envoi est vu par toute la frame) est donc le comportement naturel de Vulkan.
- **Hors frame** (chargement, entre deux frames) : staging pris dans le pool hôte, copie mise en attente et enregistrée au
  `beginFrame` suivant (« les uploads faits entre deux frames comptent pour la suivante »), staging rendu avec cette frame. Au-delà
  de 64 Mo en attente (gros chargement), une soumission immédiate puis `vkQueueWaitIdle` (au chargement seulement).
- Un `STATIC` avec contenu initial suit le même chemin ; un envoi plus grand que la région a son staging temporaire.
- **Barrières** : en tête du command buffer d'envois, une barrière « lectures des soumissions précédentes → écritures de copie »
  (même file : elle couvre la frame précédente encore en vol) ; à sa fin, une barrière globale « copie → lectures de sommets,
  d'index, de blocs et d'échantillonnage », les textures rendues à leur layout de repos (§6).

### 4.5 Destruction

- `destroyLater` (tout fil, file concurrente) → au `beginFrame(n)`, une fois la timeline ≥ n − 2 : `vkDestroy*` et mémoire
  rendue. C'est la règle de GL (« quand la frame `index + framesInFlight` commence »). Un pipeline part avec son programme, un
  `ResourceSet` par `vkFreeDescriptorSets`.
- `deferDestruction` et `DeferredDeletions` : inchangés (ils servent `ResourceManager`).
- `close()` : `vkDeviceWaitIdle`, tout détruit, cache de pipelines écrit, périphérique puis instance détruits.
- `abandon()` : **aucun appel Vulkan** (contrat de R2.5) ; tout est marqué détruit, la mémoire reste au processus, qui s'arrête
  (un abandon suit un périphérique perdu).

## 5. Frames et synchronisation

- **Deux frames en vol**, numérotées à partir de 1. Par créneau : un `VkCommandPool` (`TRANSIENT`) remis à zéro au
  `beginFrame`, deux command buffers primaires, **envois** puis **passes** (passes, copies, relectures, résolution finale),
  soumis ensemble par un `vkQueueSubmit2`.
- **Une timeline** (V3) : la soumission de la frame n la porte à n. `beginFrame(n)` attend n − 2 (`vkWaitSemaphores` par pas
  d'1 s, `DeviceLostException` après 10 s : `FrameFences`, **déménagé dans `render`**, avec une source Vulkan). Un ticket de
  relecture est prêt quand le compteur atteint n. Anneaux, staging et destructions suivent la même valeur.
- **Swapchain** : sémaphores binaires (la présentation n'accepte qu'eux) : un `acquired` par créneau, un `rendered` **par image
  de la swapchain** (un sémaphore de présentation ne se réutilise qu'une fois son image réacquise).
- **La fenêtre est une image à nous** : couleur MSAA 4 au format de la swapchain (BGRA8 en général, BGRA8 aussi sans fenêtre :
  mêmes pipelines) et profondeur MSAA 4 (`DEPTH24`), comme le framebuffer 0 de GL (4 échantillons). Les passes sur
  `frame.window()` y dessinent, en `LOAD` de l'une à l'autre.
- **Acquisition tardive**, dans `Frame.close()` : (1) fermer la passe restée ouverte ; (2) `vkAcquireNextImageKHR` ; (3) une passe
  de résolution sans dessin (couleur MSAA en `LOAD`, `resolveImageView` = l'image de la swapchain, mode `AVERAGE` : il suffit de
  l'usage `COLOR_ATTACHMENT`, toujours offert) ; (4) la capture demandée : copie de l'image de la swapchain vers un buffer de
  relecture si la surface offre `TRANSFER_SRC` (demandé alors à la création), sinon une seconde résolution dans une image à nous,
  copiée, comme sans fenêtre ;
  (5) passage en `PRESENT_SRC` ; (6) soumission (attend `acquired`, signale `rendered[i]` et la timeline) ; (7)
  `vkQueuePresentKHR`. `beginFrame` n'attend jamais la swapchain ; en FIFO, l'attente est à l'acquisition.
- **Mode de présentation** (V11) : la synchronisation verticale est **un réglage logiciel de l'application**, lu au démarrage
  et changeable en cours de route (`setVsync(boolean)` côté fenêtre, neutre : intervalle d'échange sous GL, mode de
  présentation sous Vulkan, swapchain refaite à la fermeture suivante). Avec : `FIFO` (toujours présent). Sans :
  `MAILBOX` > `IMMEDIATE` > `FIFO`. Le défaut de gale reste **sans** (éditeurs, vérifications) ; le jeu l'active par défaut
  dans ses options ; `-Dgale.vsync=true|false` force le réglage (vérifications, essais). Images : `minImageCount + 1`, borné à `maxImageCount`
  (0 : sans borne).
- **Redimensionnement** : `WindowListener.resized` → `setWindowSize` entre deux frames (déjà le chemin de GL) → images de la
  fenêtre refaites (les anciennes par `destroyLater`), swapchain marquée périmée ; refaite à la fermeture suivante :
  `vkQueueWaitIdle` (au redimensionnement seulement), nouvelle swapchain avec `oldSwapchain` ; l'ancienne, ses vues et ses
  sémaphores partent par la file de destruction des frames (l'attente de la file ne couvre pas celle du moteur de présentation sur
  ses sémaphores ; `VK_EXT_swapchain_maintenance1`, s'il est là, donne des *fences* de présentation pour le savoir exactement). `OUT_OF_DATE` à l'acquisition : refaite, une nouvelle acquisition ; à la présentation : refaite à la frame
  suivante ; `SUBOPTIMAL` : présentée, puis refaite. Taille 0 (fenêtre réduite) : frame enregistrée et soumise (la timeline et
  les destructions avancent), sans acquisition ni présentation. Swapchain et image de la fenêtre de tailles différentes
  (course au redimensionnement) : résolution sur l'intersection.
- **Capture** (`captureWindow`, `FrameCapture`) : copie dans la même soumission, attente de la timeline n à la fermeture, puis le
  consommateur (lignes déjà de haut en bas ; BGRA → RGBA). L'arrêt est accepté : c'est pour les tests et la capture, et GL lit de
  façon synchrone lui aussi.
- **Sans fenêtre** (`VulkanSurface.createSurface` rend 0) : pas de swapchain ; à la fermeture, résolution dans une image à nous
  seulement si une capture est demandée, puis soumission. Le reste est identique.
- **Exception** : une frame fermée par une exception ferme sa passe, soumet ce qui est enregistré (la timeline doit avancer) et
  présente. `VK_ERROR_DEVICE_LOST` où que ce soit : `DeviceLostException`.
- **Fil** : tout sur le fil de rendu = le fil de la boucle de la fenêtre (SDL et headless : celui de `Gale.run` ; plus d'EDT). Une
  seule file (graphique, transfert, présentation) ; pas de file de transfert asynchrone dans R6.

## 6. Les objets de l'API

| API | Vulkan | Notes |
|---|---|---|
| `GpuBuffer` | `VkBuffer` + sous-allocation `DEVICE_LOCAL` ; usages traduits, `TRANSFER_DST` toujours (staging) | `DYNAMIC` : §4.4 ; règle d'un envoi par frame de `UploadTracker` (commune) |
| `TransientSlice` | tranche de l'anneau mappé | `memory()` est le segment mappé |
| `GpuTexture` | `VkImage` optimal (`CUBE_COMPATIBLE` pour un cube) + une vue complète pour l'échantillonnage ; une vue par `TextureView` (niveau, couche) faite à la demande pour les attachements, gardée avec la texture | formats : RGBA8 → `R8G8B8A8_UNORM`, `_SRGB`, BGRA8 → `B8G8R8A8_UNORM`, R8, RG8, RGBA16F → `R16G16B16A16_SFLOAT`, R32F, DEPTH16 → `D16_UNORM`, DEPTH24 → `X8_D24_UNORM_PACK32` ou `D32_SFLOAT`, DEPTH32F, DEPTH24_STENCIL8 → `D24_UNORM_S8_UINT` ou `D32_SFLOAT_S8_UINT` |
| `Sampler` | `VkSampler` en cache par `SamplerDesc` | `compare` → `compareEnable` ; bord, anisotropie |
| `ShaderProgram` | `VkShaderModule` par étage, depuis `X.vert.spv` (sets et bindings d'origine ; seul `.gl` est réécrit) et la réflexion (`NativeOutputs`, `ProgramLinker`, comme GL et null) | **programme hérité refusé** : `RenderException` « GLSL 400 shader: port it (SHADER_LINT.md), Vulkan loads native shaders only » |
| `SetLayout` | `VkDescriptorSetLayout` internée : `RING_BLOCK` → `UNIFORM_BUFFER_DYNAMIC`, `BUFFER_BLOCK` → `UNIFORM_BUFFER`, `TEXTURE` → `COMBINED_IMAGE_SAMPLER` × `count` ; étages `ALL_GRAPHICS` | décision de R2.1 |
| disposition de pipeline | (set 0, set 1, set 2) + plage de push de 128 o `ALL_GRAPHICS`, internée ; un set absent = disposition vide | même plage partout : les push constants survivent au changement de pipeline |
| `Pipeline` | `VkPipeline` par (programme, `VertexLayout`, `Topology`, `PolygonMode`, `BlendState`, disposition de passe : formats couleur, format profondeur, échantillons) | le reste de `PipelineState` est dynamique (ci-dessous) |
| `ResourceSet` | `VkDescriptorSet` d'un pool durable (256 sets, `FREE_DESCRIPTOR_SET`), écrit une fois | un set qui porte un `Ring` a une variante par buffer d'anneau |
| `bindSet` + `UniformData` d'anneau, `setDrawUniforms` | tranche par `RingBlockCache`, **offset dynamique** | `setDrawUniforms` prend un set du périphérique (un par disposition de set 2 et par buffer d'anneau) |
| `pushConstants` | `vkCmdPushConstants` (128 o au plus, std430) quand la version change | — |
| `RenderPassDesc` | `vkCmdBeginRendering` : vues, `loadOp`/`storeOp`, valeurs d'effacement, `resolveImageView` + `AVERAGE` (couleur) ou le mode de `DepthResolve` | `ANY` → `SAMPLE_ZERO` |
| `clearColor`/`clearDepth` d'un rectangle | `vkCmdClearAttachments` | rectangle converti en Y pour la fenêtre |
| viewport, scissor, blend constant | `vkCmdSetViewport/Scissor/BlendConstants` | scissor borné à la cible |
| `copyBuffer`, `copyTexture`, `blit` | `vkCmdCopyBuffer`, `vkCmdCopyImage`, `vkCmdBlitImage`, dans une frame hors passe, avec leurs transitions (`BarrierPlanner`, `VkTransfers`) | la fenêtre n'est que la cible d'un `blit` (un seul échantillon), jamais la source ni la cible d'une copie ; `LINEAR` seulement sur les formats `SAMPLED_IMAGE_FILTER_LINEAR` (`DeviceCapabilities`) |
| `generateMipmaps` | chaîne de `vkCmdBlitImage` `LINEAR`, un niveau à la fois, toutes les couches dans une même région | formats avec `BLIT_SRC`, `BLIT_DST` et filtre linéaire ; mêmes valeurs que `glGenerateMipmap` aux tailles qui se divisent par deux (mesuré) |
| `readback` | `vkCmdCopyImageToBuffer` vers un buffer de relecture, ticket sur la timeline | lignes retournées pour une cible hors écran (voir Y) |
| `pushDebugGroup` | `vkCmdBeginDebugUtilsLabelEXT` ; labels des objets par `vkSetDebugUtilsObjectNameEXT` sous debug | — |

**États dynamiques** (cœur 1.3) : viewport, scissor, constante de blend, *depth bias* (valeurs et activation), largeur de ligne
(si `wideLines`), mode de culling, face avant, test, écriture et fonction de profondeur. Ils sont posés au dessin par différence.
Il y a donc moins de `VkPipeline` que de `PipelineState` (les variantes « profondeur ou non » d'ewol partagent un pipeline).
Multi-échantillonnage = celui de la passe ; pas de stencil ; un même `BlendState` sur chaque attachement couleur (pas
d'`independentBlend`).

**Spécialisation et cache disque** (V4). Le `VkPipeline` naît au premier dessin dans une disposition de passe (formats connus au
`beginPass`) : un à-coup la première fois. Le pipeline retient les quatre dernières dispositions où il a servi, avec leur
`VkPipeline` (`VulkanPipeline.specialised`), et la passe le pipeline de son dernier dessin : la clé du programme (`VkPipelineKey`,
un hachage de tout l'état) n'est faite qu'à la première rencontre d'une disposition (2026-12-14, « Coût CPU d'une frame » au §9.1).
Le cache `VkPipelineCache` est relu à la création (en-tête vérifié : fabricant,
périphérique, `pipelineCacheUUID` ; sinon ignoré) depuis `<dossier de cache>/<pipelineCacheUUID>.bin`. Le dossier de cache suit la
plateforme : Linux `$XDG_CACHE_HOME/atriasoft/gale/vulkan/` (`~/.cache` par défaut), Windows
`%LOCALAPPDATA%\atriasoft\gale\vulkan\`, macOS `~/Library/Caches/atriasoft/gale/vulkan/` ; **l'application peut le fixer au
démarrage** par l'API (`Gale` / options de lancement : un jeu sous Steam y met un dossier à lui) ; sinon le défaut de la
plateforme. Il est écrit à la fermeture et, à la fin d'une image, quand 64 créations se sont faites depuis la dernière écriture
(copie des données sur le fil de rendu, écriture par un fil de fond ; fichier temporaire puis renommage atomique, 64 Mo au plus). `-Dgale.vk.pipelineCache=off|CHEMIN` ; les vérifications tournent en `off`.

**Pipelines faits d'avance** (2026-12-28, `RenderDevice.prepare(Pipeline, PassFormats)`). `VkPipelineJob` porte une compilation :
`vkCreateGraphicsPipelines` seul tourne sur un fil `gale-vk-pipelines` (la spécification le permet : `VkPipelineCache` est
synchronisé par l'implantation, les modules et la disposition ne sont que lus) ; noms, compteurs, erreurs et mise en table du programme restent au fil
de rendu, au premier dessin (`VkPipelines.adopt`). Un travail que personne n'a commencé est fait par le dessin lui-même ; un travail
en cours est attendu. À la libération du programme, ses travaux sont abandonnés **avant** la destruction des modules (un travail en
cours est attendu, son pipeline détruit). `VkPipelines.ahead()` compte ceux qui ont servi. Vérifié par `VkPassChecks` : les
mêmes dessins, relus au pixel, avec et sans.

**Liaisons faites d'avance** (2026-12-28, `VkLinking`). Le coût de `Linker.downcallHandle` est par signature et par options, gardé
ensuite par le JDK : `VkBindgen` écrit les signatures de chaque table (`signatures()`, `commandSignatures()`), et des fils les
demandent (`Vk.linkAhead`) pendant que le chargeur et le pilote s'ouvrent. Aucun code natif n'est appelé.

**Transitions d'images** (*synchronization2*). Chaque texture a un **layout de repos** : `READ_ONLY_OPTIMAL` si elle est `SAMPLED`
(layout générique de *synchronization2*, couleur et profondeur), sinon `ATTACHMENT_OPTIMAL`. **Invariant** : entre deux
opérations, une texture est à son repos. Transitions seulement au `beginPass` (attachements → `ATTACHMENT_OPTIMAL`, depuis
`UNDEFINED` si la passe ne charge pas), à la fermeture de la passe (retour au repos), autour des copies, blits, mips, relectures
et envois. Jamais de barrière dans une passe (la validation commune refuse déjà une texture échantillonnée et attachée à la même
passe). `beginPass` pose une barrière par attachement, même déjà en `ATTACHMENT_OPTIMAL` : deux passes de suite sur la fenêtre
ont besoin de la dépendance écriture → lecture. Le plan des barrières (état, usage → étages, accès, layouts) est une classe pure,
`BarrierPlanner`, testée seule.

**Re-liaison des sets.** Les règles communes (`PassRules`) disent ce qui est lié pour l'API. Le backend garde, par index de set, le
`VkDescriptorSet` et la disposition avec laquelle il l'a lié. Au dessin, il relie chaque set utilisé par le pipeline que Vulkan a
perturbé (autre disposition à cet index ou en dessous) ou dont l'offset a changé. « Un set que le nouveau programme n'utilise pas
reste lié » vaut donc pour l'API ; la perturbation propre à Vulkan est invisible aux appelants. **Pas de pool par frame** (écart
avec le plan, qui prévoyait un pool par frame pour le set 0) : les sets d'anneau ne changent que d'offset d'un dessin à l'autre.

**Y.** Fenêtre retournée par un viewport de hauteur négative (`y = H − y_gl`, `height = −h`), cibles hors écran non retournées,
face avant inversée par l'état dynamique (`RENDER_API.md` §7) ; scissor, rectangles d'effacement et `renderArea` convertis pour
la fenêtre (`y' = H − y − h`) ; relecture d'une cible hors écran retournée sur le CPU (la mémoire est celle de GL), celle de la
fenêtre non. Une classe pure, testée. Dans la fenêtre, `gl_FragCoord.y` et `dFdy` comptent
du haut sous Vulkan et du bas sous GL (seul le tramage de `fogComposite.frag:193` s'en sert : sans effet visible, toléré).

## 7. Fenêtre et surface

Ce que `window` gagne (aucun type Vulkan : des `MemorySegment` et des `long`) :

```java
/** Vulkan: what the instance needs and the surface made from it (SDL_Vulkan_*, or nothing for the headless window). */
public interface VulkanSurface extends RenderSurface {
	/** Instance extensions the surface needs (VK_KHR_surface and the platform's); empty when nothing is presented. */
	List<String> instanceExtensions();
	/** The VkSurfaceKHR made from the instance; 0 when the window presents nothing (offscreen). */
	long createSurface(final MemorySegment instance);
	/** Size in pixels of what is presented (SDL_GetWindowSizeInPixels). */
	Vector2i pixelSize();
	/** The vertical sync of the window now (WindowBackend.setVsync), read at each frame close (R6.7). */
	boolean vsync();
}
```

- `runWithContext` d'une `VulkanSurface` lance le travail tel quel (aucun contexte à rendre courant).
- `WindowBackendProvider.defaultFor(RenderApi)` et `RenderBackendProvider.unavailable()` (§2).
- `HeadlessWindow` montre `VULKAN` : sa surface est une `VulkanSurface` sans extension, `createSurface` rend 0 (cible hors
  écran). `-Dgale.backend=vulkan -Dgale.window=headless` fait tourner une application gale sans serveur X.
- `SurfaceListener` et `FrameDriver` ne changent pas : le périphérique présente dans `Frame.close()`, et le `true` de `drawFrame`
  dit seulement qu'une frame a été dessinée.
- **Fenêtre SDL3 minimale** (R6.7), `window.sdl.SdlWindow`, FFM sur `libSDL3.so.0` : `SDL_Init(VIDEO)`, `SDL_CreateWindow` avec
  `SDL_WINDOW_VULKAN | SDL_WINDOW_RESIZABLE`, boucle sur le fil appelant comme `HeadlessWindow` (`SDL_PollEvent` : fermeture
  demandée, `PIXEL_SIZE_CHANGED` → `resized`, réduite ou rendue, exposée → redessin), titre, taille, position. Le reste (entrées,
  curseur, capture du pointeur, écrans, plein écran) journalise « S1 ». Elle ne montre que `VULKAN` dans R6, avec la priorité
  la plus haute pour lui.
- **Quand SDL3 remplace AWT pour le jeu** (V5) : **la fenêtre minimale dans R6, les entrées et la bascule du jeu en S1.**
  (1) La présentation (swapchain, `OUT_OF_DATE`, redimensionnement, modes) fait partie de la justesse du backend et doit être
  vérifiée dans R6 ; avec le pilote `offscreen` de SDL et `VK_EXT_headless_surface` de lavapipe, elle l'est sans serveur X.
  (2) Les entrées sont un autre chantier, plus gros (correspondance des touches d'ewol, `TypedCharacters` →
  `SDL_EVENT_TEXT_INPUT`, souris relative pour la capture, manettes, HiDPI), qui touche aussi GL (contexte `SDL_GL_*` pour
  `gale-gl`) et le comportement du jeu : il mérite son lot. (3) Personne ne joue sous Vulkan avant la fin de R4 (la façade lève) :
  les entrées sous Vulkan ne servent à rien dans R6. S1 peut donc avancer en parallèle de R4 : **écart avec le plan**
  (`RENDER_BACKENDS.md` §7 place S1 après R6bis), S1 devient une condition de R6bis. En S1, la fenêtre garde la
  propriété des entrées (elle pompe les événements sur le fil de rendu et les traduit en `WindowListener`, comme `AwtWindow`) :
  le modèle ne change pas.
- **Éditeurs AWT** : restent en GL. `AwtWindowProvider.supports(VULKAN)` est faux (aucune `AwtSurfaceFactory` pour Vulkan) et
  `Backends` refuse déjà `vulkan` + `awt` avec un message. `AWTVKCanvas` est du LWJGL, contraire à D6 : AWT + Vulkan voudrait JAWT
  par FFM (la fenêtre X11 du canvas → `vkCreateXlibSurfaceKHR`), un lot ultérieur, seulement si les éditeurs doivent quitter GL.

## 8. Ce que R6 peut valider avant la fin de R4

Sous Vulkan, la façade et `GlInterop` lèvent (R2.8) et seuls les shaders natifs se chargent. Le jeu (5 scènes) ne tourne donc
pas sous Vulkan tant que R4 n'a pas mis à 0 les cliquets de la façade d'ewol, ege, eMapRender, loader3d et dementia, et porté
leurs shaders. Avant cela :

1. **`vk-device-check`**, l'équivalent de `gl-device-check` : `VkDeviceSmoke` (sources de test), lavapipe forcé, sans X, sous
   `gale.debug` et validation de synchronisation : un objet de chaque sorte, effacement et relecture à l'octet, envois relus,
   frames et destructions, croissance de l'anneau, **0 message de validation**.
2. **La moitié API d'`apicheck` sous Vulkan.** Constat : les cellules 0 à 7 et 9 dessinent avec des shaders **hérités**
   (`data/apicheck/*`, `#version 400 core`) que Vulkan refuse ; seule la cellule 8 (`sample/litShadow`) est native. R6.0 leur
   ajoute des jumeaux natifs, et `ApiCheckRun` lance le mode API (`ApiCheckApplication`, déjà sans dessin de façade en cellule
   7) par `Gale.run` sur le backend choisi, puis écrit `api-mode.rgba` par `captureWindow`. **Référence** : le mode API sous GL
   (AWT, llvmpipe, Xvfb), lui-même égal à l'`api.rgba` de `RenderApiCheck` hors cellule 7 (0 px). **Vulkan** : headless,
   lavapipe, sans X. Comparaison par cellule, tolérances mesurées en R6.5 et écrites dans le script ; attendu près de 0 (même
   rastériseur), écarts possibles sur la résolution MSAA (cellules 5 et 9), le *depth bias* (cellule 2) et la relecture (cellule 5).
3. **La swapchain** (R6.7) : pilote `offscreen` de SDL + `VK_EXT_headless_surface`.
4. **Les dessinateurs migrés** : le ciel de dementia (R2.9) n'a que l'API et des shaders natifs. Un banc dans dementia (le ciel
   dans une `RenderTarget` par `ViewPass.onTarget`, GL contre Vulkan headless) en ferait le premier shader du jeu sous Vulkan :
   proposé après R6.5, hors de gale. Les passes d'ombres (pilote 1) non : leurs lanceurs dessinent encore par la façade.
5. **« R6 passe les images de référence » exige en vrai** : (a) R4 fini pour tous les modules dessinés dans les 5 scènes
   (cliquets de la façade à 0 : aucun `OpenGL.` n'atteint la façade qui lève) ; (b) tous leurs shaders natifs (la roue de
   secours `-R --sdub` de §5.3 de `RENDER_API.md` n'est pas prévue) ; (c) la capture de dementia sous
   `-Dgale.backend=vulkan -Dgale.window=headless` (sans X), par `FrameCapture` et `captureWindow` ; (d) une tolérance par scène,
   GL contre Vulkan, mesurée alors (MSAA de llvmpipe contre lavapipe, mips, D24 contre D32F s'il y a substitution, `gl_FragCoord`
   de `fogComposite`). La partie complète (`smoke.sh`) demande en plus les entrées de S1. D'où R6.10, la porte de R6bis.

## 9. Découpage

Un lot = un ou deux commits dans gale, build vert, 5 scènes inchangées (GL n'est pas touché, sauf R6.0). « vk-device-check » =
`tools/vk-device-check.sh` : lavapipe forcé, sans X, sous `lourd -c`, debug et validation de synchronisation, 0 message.

| Lot | Contenu | Testé par |
|---|---|---|
| **R6.0** apicheck prêt (GL seul) | jumeaux natifs des shaders d'`apicheck` (`in_depthMap` en push constants), ressources de test construites par les scripts comme `litShadow`, leurs réflexions commises en fixtures (`tools/refresh-shader-fixtures.sh`) : `HeadlessApiCheckTest` reste sans outil ; `ApiCheckRun` (mode API par `Gale.run`, `api-mode.rgba` par `captureWindow`) ; `RingAllocator` et `FrameFences` déménagent de `render.gl` à `render` (purs, publics) | `render-api-check.sh` inchangé, 0 px, deux passages ; mode API natif sous GL = grille API héritée hors cellule 7, 0 px ; tests purs déplacés |
| **R6.1** liaisons, instance, périphérique | `VkBindgen`, `tools/vk-bindings.sh`, `tools/vk-subset.txt`, `render.vk.ffi` commis ; chargement des fonctions, instance (couches, messager), choix du GPU, `VkDevice` brut (file, pool, timeline) ; pas encore de `RenderDevice` | `VkBindingsFreshTest`, tests purs du choix du GPU ; vk-device-check : une image RGBA8 64² effacée par `vkCmdBeginRendering` en `CLEAR`, copiée vers un buffer hôte : octets exacts ; affiche les capacités de lavapipe (§12) |
| **R6.2** mémoire et objets | `BlockAllocator` (pur) et `VkMemory` ; `VkRenderDevice` : `createBuffer`, `createTexture` et vues, `sampler`, `upload` (staging hors frame), `destroyLater`, `capabilities()` | tests purs de l'allocateur (meilleur ajustement, fusion, dédiées, réserves, budget) ; vk-device-check : buffer et texture envoyés puis relus à l'octet ; 1000 créations et destructions, compteurs de l'allocateur revenus à 0 |
| **R6.3** frames | `beginFrame`/`close`, deux command buffers, timeline, anneaux de frame et de staging, `DeferredDeletions`, tickets de relecture, fenêtre hors écran (MSAA 4 + résolution), `captureWindow` ; `VkBackendProvider` enregistré (priorité 50) ; `HeadlessWindow` montre Vulkan, `defaultFor` | vk-device-check : 5 frames, destruction à n + 2, anneau qui grandit, effacement de la fenêtre capturé ; une appli qui efface, par `Gale.run` headless + vulkan (dans le script, pas dans `mvn test`) |
| **R6.4** programmes et pipelines | modules SPIR-V, dispositions de sets et de pipeline, `VkPipeline` par disposition de passe, états dynamiques, cache disque ; programme hérité refusé | tests purs (clé sans les états dynamiques, tables de formats et d'états) ; vk-device-check : `litShadow` et les programmes natifs d'`apicheck` dans deux dispositions de passe ; cache écrit, relu au second passage |
| **R6.5** passes et dessins | `beginRendering` et transitions (`BarrierPlanner`), load/store, résolutions, effacements de rectangle, viewport, scissor et Y, sommets, index, anneau, sets (durables, variantes d'anneau, set 2 seul), push constants, re-liaison ; mesure du coût d'un dessin (§1.4) | tests purs (Y, barrières) ; `render-api-check.sh --backend vulkan` : `api-mode.rgba` sous lavapipe contre la référence GL, tolérance par cellule écrite dans le script, 0 message de validation |
| **R6.6** copies, mips, étiquettes | `copyBuffer`, `copyTexture`, `blit`, `generateMipmaps`, groupes et noms de débogage | vk-device-check : mips d'un damier relus, comparés à GL avec tolérance ; noms visibles dans les messages de validation |
| **R6.7** fenêtre SDL3 minimale et swapchain | `SdlWindow` (§7), `VulkanSurface`, swapchain, acquisition tardive, sémaphores par image, `OUT_OF_DATE`, redimensionnement, réduction, `gale.vsync` | `tools/vk-swapchain-check.sh` : pilote `offscreen` + `VK_EXT_headless_surface`, lavapipe, sans X : 300 frames, 3 redimensionnements, 0 message, une capture égale à celle du hors écran ; essai à la main sur l'écran (NVIDIA), par l'utilisateur |
| **R6.8** repli automatique | `unavailable()` avant la fenêtre, repli sur GL annoncé une fois si Vulkan n'est pas demandé, refus nommé s'il l'est | `BackendsTest` (fournisseurs factices) ; `VK_DRIVER_FILES` vers un fichier absent → GL et le message |
| **R6.9** doc | `RUNTIME.md` (propriétés, choix, repli), `API.md`, `CLAUDE.md`, faits de chaque lot ici | relecture |
| **R6.10** images et partie (**faite** : images en R4.2i le 2026-12-08, partie fenêtrée le 2026-12-09 ; reste l'essai de l'utilisatrice sur son GPU) | capture de dementia sous Vulkan headless ; tolérances par scène ; partie complète sous SDL3 | `reference-images.sh compare --backend vulkan` (9 scènes) ; `smoke-vulkan.sh` ; `smoke.sh --backend=vulkan` (entrées de la fenêtre, menus), `smoke-inputs.sh`, `smoke-window.sh` (swapchain, redimensionnement, réduction, plein écran) ; l'essai à la main ouvre R6bis (Vulkan par défaut) |

Ordre : R6.0 → R6.6 en suite ; R6.7 et R6.8 dès R6.3 (le fournisseur y est enregistré). Le banc du ciel (dementia, §8.4) après R6.5.

### 9.1 Faits des lots

**Correction V7 (2026-12-04).** `gale.debug` est maintenant la propriété neutre pour de bon : `render/DebugSetting.enabled()` lit `gale.debug`, sinon l'alias `gale.glDebug` (journalisé une fois), pour `GlDevice`, `VulkanInstance` et `VkBackendProvider` ; avant, chaque backend ne lisait que la sienne. `gale.vk.validationFatal` exige toujours le debug.

**État au 2026-12-13.** R6.0 à R6.10 sont faits, et **R6bis aussi** (Vulkan par défaut, OpenGL en repli : « Faits de R6bis » au §2) : l'essai de l'utilisatrice sur son GPU (ci-dessous) a eu lieu le 2026-12-13, GL ≈ 158 i/s contre Vulkan ≈ 150 i/s sur Radeon 780M, RADV Mesa 26.3.1, 165 Hz, les deux fluides. (R4 et S1 avaient levé ce qui bloquait R6.10 le 2026-12-04.)
Le mode d'emploi est dans `RUNTIME.md` (propriétés, environnement, choix, repli, cache, synchronisation verticale, fenêtres) et
`API.md` (« Vulkan: what lot R6 added to the API »).

- **Vérifié, sur lavapipe seulement** (jamais un vrai GPU, sans X) : `vk-device-check.sh`, `vk-swapchain-check.sh`,
  `vk-fallback-check.sh`, `render-api-check.sh --backend vulkan` (0 message de validation, synchronisation comprise, 1 et 4 échantillons,
  avec et sans debug) ; côté GL `gl-device-check.sh` et les scènes de dementia (0 px) ; `mvn test` ne charge ni `libvulkan` ni SDL3.
- **R6.10, la moitié « images » faite (2026-12-08, lot R4.2i de `RENDER_R4_EWOL.md`, §10)** : dementia entier (3D, insets, HUD et menus
  d'ewol) sous Vulkan sans écran, lavapipe seule, validation et synchronisation, 0 message : `reference-images.sh compare --backend
  vulkan`, **les 9 scènes** contre les références GL (8 avant le contournement de `selectCascade` : `night_fog_msaa` se dessine depuis le 2026-12-08), des bornes **par région** mesurées (HUD, texte, barres de glyphe, insets, arme,
  arêtes de la 3D ; aucun seau ouvert : un pixel à 255 échoue), quatre tirages égaux à l'octet par scène, chaque différence expliquée
  (ewol et le HUD à 0 ou 1 pixel près, sauf le connecteur des armes d'une même touche, décalé d'une rangée (comparé une rangée plus bas) ; la 3D : arêtes, arrondis de
  dégradés et de mélange) ; `night_fog_msaa` ne tournait pas (plantage de Mesa, comme le banc), elle tourne avec le contournement. **`smoke-vulkan.sh`** joue le terrain
  d'entraînement 600 images sous Vulkan sans écran, le joueur piloté par l'API de débogage : état 0, 0 message. **Partie fenêtrée faite (2026-12-09)**, sur lavapipe seule, Xvfb à soi, validation et synchronisation, 0 message :
  `tools/smoke.sh --backend=vulkan` (option nouvelle, avec `--window` ; `-Dgale.backend=vulkan -Dgale.window=sdl`, pilote vidéo `x11` de SDL) ;
  `SMOKE_BACKEND=vulkan tools/smoke-inputs.sh OUT sdl` (z, souris, molette, é et &, Échap deux fois : 15 contrôles verts, comme sous GL + SDL) ;
  le menu ouvert par Bas et Entrée, le laboratoire (`--lab`), le terrain d'entraînement ; `tools/smoke-window.sh` : trois redimensionnements, plein écran
  demandé au gestionnaire de fenêtres (awesome, `SMOKE_WM=1`) puis rendu, huit redimensionnements sans attente, deux réductions et restaurations : la
  swapchain est refaite à chaque taille (`Vulkan swapchain made again: WxH`), rien n'est présenté pendant la réduction, aucune capture noire, 0 message.
  Les filets : dementia à 0 px sous GL (9 scènes) et sous `REF_WINDOW=sdl`, `compare --backend vulkan` 9 scènes dans leurs bornes, `smoke-vulkan.sh` 600 images.
  **Pas de champ de texte dans les menus de dementia** (ni `Entry` ni saisie : les touches sont lues une à une) : la saisie de texte sous Vulkan, `ê` par la
  touche morte comprise, est prouvée par `tools/sdl-x11-input-check.sh --backend vulkan` (tout vert). Le plein écran du jeu n'a pas de touche (`SdlWindow.setFullScreen`
  ne fait que journaliser) : c'est l'état du gestionnaire de fenêtres qui a été suivi.
  **Le plantage de lavapipe revenait** (JVM mort, SIGSEGV à l'adresse 8, une fois sur deux dans `smoke-inputs.sh` sous SDL, jamais sans fenêtre) : le contournement du
  2026-12-08 ne couvrait pas le chemin. La lecture fautive était `in_cascadeSplits[i]` à `i == 0` **en tête de la boucle** de `selectCascade` (`ecx` = 0xe0 = le mot 224 du bloc
  `View`, le premier des découpages, dans les trois `hs_err`) : même défaut, même instruction (`cmp [rdx+8], ecx`, `rdx` nul). Correction dans ege (`csm_view.glsl` et `csm.glsl`) : plus de boucle ni de lecture
  indicée, les trois découpages lus en ligne droite avec des indices constants, le plus petit étage dont la borne est dépassée gagne (mêmes valeurs, mêmes pixels : 0 px sous GL) ;
  6 passages sur 6 du scénario d'entrées sous Vulkan, contre 4 échecs sur 7 avant ; `CascadeSelectionSourceTest` garde la forme (pas de boucle, indices constants, les deux fichiers égaux).
  **Si un SIGSEGV à l'adresse 8 revient**, `smoke.sh` écrit `OUTDIR/hs_err.log` : `RCX` donne le mot du bloc lu (224 + 4 × i pour les découpages).
  Détails du plantage et de son analyse (2026-12-08) :
  `night_fog_msaa` et le jeu joué avec les ombres du soleil faisaient mourir le JVM sous
  lavapipe (SIGSEGV à l'adresse 8) : **un défaut du JIT de lavapipe (Mesa 26.3.1), pas de notre code** (cause trouvée
  le 2026-12-08, `RENDER_R4_GAME.md` §9). Une lecture du bloc `View` dans une branche qu'aucun pixel ne prend (`in_cascadeSplits[i - 1]`
  de `selectCascade` à `i == 0`) passe par le pointeur de descripteur du pixel 0, nul quand ce pixel n'est pas entré dans la boucle ;
  cela dépend des pixels qui prennent la branche des ombres (d'où le chemin), ni de la carte d'ombre ni du nombre d'échantillons, et un
  vrai GPU n'exécute pas cette lecture. **Contournement de shader appliqué le 2026-12-08, insuffisant, remplacé le 2026-12-09 (ci-dessus)** (ege `csm_view.glsl` et `csm.glsl` : la borne
  proche portée d'une itération à l'autre, mêmes valeurs ; filets GL à 0 px, `RENDER_R4_GAME.md` §9) : `night_fog_msaa` se dessine (bornes
  mesurées, scène activée dans les deux scripts), `smoke-vulkan.sh` passe avec les ombres `low` et `high` (600 images, 0 message), et son
  défaut est de nouveau les ombres du jeu. Le programme de reproduction reste pour un rapport en amont (Mesa, lavapipe / gallivm).
- **Essai de l'utilisatrice sur son GPU (fait le 2026-12-13, voir l'état ci-dessus ; la commande ci-dessous reste valable pour un autre GPU. Ici seule lavapipe a tourné)** : le jeu sous Vulkan dans la fenêtre SDL3. Depuis `jatria_soft/` :
  ```
  sudo pacman -S vulkan-validation-layers
  island sync
  dementia/tools/play.sh --build-all
  JAVA_TOOL_OPTIONS="-Dgale.backend=vulkan -Dgale.window=sdl -Dgale.debug=true" dementia/tools/play.sh --no-build --keys=azerty 2>&1 | tee /tmp/dementia-vulkan.log
  ```
  (`island sync` met à jour tous les modules ; `--build-all` compile et installe le moteur puis lance le jeu, une seule fois : le fermer. Ajouter `-Dgale.vsync=false` pour voir les images sans frein ;
  une seconde fois sans `-Dgale.debug=true`, plus lent, pour juger la fluidité. `JAVA_TOOL_OPTIONS` s'ajoute à celui qui existe déjà.)
  **À regarder** : le menu (souris, flèches, Entrée), « New Game » ou `--mode=training`, la visée à la souris (la sensibilité, Q-S1-2 : brute), `z q s d`, la molette, `&` `é`,
  tir, Échap (pause), l'image (ombres, ciel, HUD comme sous GL, rien de noir ni de papillotant), redimensionner la fenêtre, la réduire et la rendre, perdre le focus, la fermer
  (le jeu doit finir sans erreur, code 0).
  **À rapporter, du journal** : la ligne `SDL window WxH pixels on the video driver '...'` (`wayland` ou `x11`), la ligne `Vulkan on <nom du GPU> ... presenting to the window 'sdl', validation layer on`,
  `Vulkan swapchain WxH, N images, FIFO|MAILBOX|IMMEDIATE`, toute ligne `WARN` ou `ERROR` de `VkDebugMessenger` (validation ; les « Loader Message » ne comptent pas), le `WARN`
  « VK_LAYER_KHRONOS_validation is not installed … runs without validation » (la couche manque : la ligne `Vulkan on` dit alors « requested but not installed »), l'exception
  `IllegalArgumentException` « cannot run, and no other is taken in its place » (Vulkan demandé par son nom ne se replie pas sur GL) et toute autre exception. Pour `VkWindowDemo` (orientation, `MAILBOX` / `FIFO`), la commande est dans les faits de R6.7.
  Restent aussi pour elle, sans urgence : le coût d'un dessin (§1.4, mesuré sur lavapipe seulement), les types de mémoire (lavapipe n'en a qu'un) et les réussites du cache de pipelines (second lancement plus rapide).
- **Limites connues** : la fenêtre n'est cible d'un `blit` qu'**à un échantillon** (Vulkan ne blitte pas dans une image
  multi-échantillon ; GL seulement à la même taille) : R4 doit passer par une passe pleine fenêtre, ou `-Dgale.vk.windowSamples=1`.
  macOS n'est pas essayé (SDL doit tourner sur le fil principal : `-XstartOnFirstThread`).
  Le cache de pipelines n'est vérifié qu'avec un dossier temporaire. `SdlWindow.setFullScreen` et le choix du moniteur ne font que
  journaliser (le jeu n'a pas de touche de plein écran).

**Coût CPU d'une frame, Vulkan contre OpenGL (2026-12-14).** Le constat : sur le GPU de l'utilisatrice (Radeon 780M, RADV,
165 Hz, une partie, même carte), OpenGL 148–163 i/s et un « draw » de FramePerf de 2,9–4,5 ms par image, Vulkan 140–154 i/s et
4,5–5,3 ms ; l'attente du GPU est faible des deux côtés. Ce qui a été mesuré ici, sans GPU (lavapipe et llvmpipe seuls) :

- **Le banc** : `dementia/tools/frame-cost.sh` (`FrameCost`, sources de test de dementia) dessine les scènes du banc 3D (`SceneFrame`,
  sans ewol) et mesure, sur le fil de rendu, une fois la scène et le JIT chauds, le temps CPU, les octets alloués et les
  **instructions en espace utilisateur** (`perf_event_open`) du dessin et du tour entier, par image. lavapipe enregistre sur le fil
  de rendu et exécute sur ses fils : le temps CPU du fil compte notre Java et l'enregistrement du pilote, pas la rastérisation.
  Les seuils du JIT sont réduits (`-XX:CompileThresholdScaling=0.05`) : à 2–4 i/s, le code d'une passe resterait interprété ou en C1,
  quand un jeu à 150 i/s l'a en C2 en quelques secondes. Le temps CPU varie d'un quart avec la charge du poste (cœur partagé,
  caches) ; les instructions non : deux versions se comparent par elles. `GALE_TREE=DIR` met les classes d'une copie de gale à la
  place des jars installés. OpenGL sur llvmpipe dessine dans les appels du fil de rendu : ses chiffres ne valent pas ceux d'un
  pilote matériel (voir plus bas pour `mesa_glthread`).
- **Le profil** (JFR, échantillonnage du temps CPU à 1 ms, images mesurées de `range`, C2) : le backend Vulkan propre
  (`render.vk`, appels FFM et enregistrement de lavapipe compris) pèse **≈ 7 à 10 %** du fil de rendu, dont les appels natifs ≈ 2 % ;
  les **règles communes** qu'il appelle (`PassRules`, `RenderRules`, `FrameRules`/`UploadTracker`), les mêmes sous OpenGL, **≈ 15 %** ;
  le reste est l'application (préparation de la scène, uniformes, lumières). Allocations : ≈ 1,57 Mo par image, dont ≈ 25 % par les
  règles communes et moins de 2 % par `render.vk`. Les postes de `render.vk` en C2 : `vkCmdPushConstants` (natif), la clé de
  pipeline (`VkPipelineKey.hashCode`, un hachage profond par pipeline et par passe), `VkDescriptors.drawSet` (un `DrawKey` et une
  recherche par dessin), les listes de la réflexion relues à chaque dessin ; le début et la fin des passes (barrières,
  `vkCmdBeginRendering`) et la soumission pèsent peu.
- **Trois changements** (commits de gale, pixels inchangés) : (1) un pipeline retient les quatre dernières dispositions de passe
  où il a été spécialisé avec leur `VkPipeline`, et la passe garde le pipeline de son dernier dessin au lieu d'une
  `IdentityHashMap` à valeur `Long` : la clé du programme n'est plus faite qu'à la première rencontre d'une disposition ; (2) la
  passe garde le dernier set de l'appareil pris pour `setDrawUniforms` (même disposition de set, même tampon de l'anneau : il vit
  autant que le tampon, que l'anneau détruit deux images après l'avoir quitté) ; (3) les dispositions de set d'un programme et la
  présence d'un bloc d'anneau sont lues dans des tableaux de `VulkanProgram`, et la fonction de tranche de l'anneau est faite une
  fois pour la frame et non à chaque bloc.
- **Mesures** (`range`, 200 images mesurées après 200 de chauffe, médiane par image du dessin, passages alternés avant / après) :
  instructions **11,97 M → 11,88 M par image (−0,7 %)**, moyennes de 8 et 7 passages, chacun à ± 0,7 % ; allocations
  **1,562 → 1,544 Mo par image (−1,1 %)** ; temps CPU du dessin 1,77–1,88 ms avant, 1,72–1,85 ms après, poste au repos
  (dans le bruit ; 3 à 6 ms quand le poste est chargé, d'où les instructions). Chaque changement seul reste sous le bruit d'un
  passage (11,92 M après le premier, 11,90 M après le deuxième, en moyenne de deux) ; au profil, le premier retire la clé de
  pipeline et la `IdentityHashMap` (≈ 1 % du fil de rendu), le deuxième les `DrawKey` (≈ 0,5 % des allocations), le troisième les
  itérateurs de la réflexion lus par la passe (≈ 1–2 % des allocations). `village_day` (dix passages de chaque) :
  les allocations baissent de même (3,585 → 3,561 Mo, −0,7 %) ; les instructions ne tranchent pas, le contenu de la scène
  changeant d'un passage à l'autre (bots, lueurs du combat) : 21,3 à 24,6 M des deux côtés, médianes 21,58 avant et 21,91 après,
  et le profil d'un passage haut met l'excès dans l'overlay de dementia (`CombatRenderer.renderOverlay`, `drawGlow`), pas dans
  `render.vk`.
- **Ce que cela dit de l'écart sur RADV.** Le Java de `render.vk` était déjà sobre, et les trois changements en retirent environ
  un dixième : ils ne rattrapent pas 1 à 1,5 ms. Rapporté au temps de l'application (le même code des deux côtés), le backend
  Vulkan coûte ≈ 0,10 (enregistrement de lavapipe compris : les appels FFM sont comptés à leur feuille Java) et le Java du backend
  OpenGL ≈ 0,10 aussi (profil du même banc sur llvmpipe, le pilote mis à part ; peu d'échantillons) ; les règles communes ≈ 0,4 des
  deux côtés. L'écart n'est donc pas dans le Java de gale. Hypothèse, invérifiable ici sans le GPU : le travail natif du pilote sur
  le fil de rendu. RADV écrit les paquets du GPU dans chaque `vkCmd*` (états, descripteurs, constantes) et fait l'ioctl de
  soumission dans `vkQueueSubmit2`, sur le fil appelant ; radeonsi confie ce travail à son propre fil (*threaded context* de
  Gallium, et glthread quand Mesa l'active), et le fil de rendu de GL n'en paie que la mise en file. Autre candidat : les tranches de
  l'anneau sont écrites dans la mémoire `DEVICE_LOCAL | HOST_VISIBLE` de l'APU, *write-combined*, quand lavapipe n'a que de la RAM
  ordinaire. Le banc headless sur OpenGL n'aide pas : llvmpipe fait son travail dans les appels du fil de rendu (494 M
  instructions par image contre 12 sous lavapipe, `mesa_glthread=true` ou non).
- **À mesurer sur le GPU (l'utilisatrice)** : une partie sous Vulkan avec
  `JAVA_TOOL_OPTIONS="-XX:StartFlightRecording:filename=/tmp/vk.jfr,settings=profile,jdk.CPUTimeSample#enabled=true,jdk.CPUTimeSample#throttle=1ms"`,
  puis la part des échantillons du fil de rendu dont la feuille est `VkDeviceFunctions.vk*` (le pilote ; ≈ 2 % sous lavapipe) :
  elle dit ce que RADV coûte, et `vkQueueSubmit2` à part ce que coûte la soumission. Si c'est le pilote, les remèdes sont hors du
  Java : moins de changements d'état par dessin, ou la soumission sur un fil à elle (≈ 0,1 ms attendu).
- **Reste, hors de `render.vk`** (le même coût sous GL) : les règles communes, ≈ 15 % du fil de rendu et ≈ 25 % de ses allocations
  au profil : `RenderRules.requireMembersAlive` construit `what + " binding " + n` pour chaque texture d'un set à chaque dessin
  (≈ 12 % de toutes les allocations), `PassRules.checkDrawState` deux fois `"draw set " + set` par set et par dessin,
  `PassRules.setPipeline` compare en profondeur les `SetLayout` et `BlockLayout` (records) à chaque pipeline (≈ 4 % du CPU),
  `UploadTracker.onSample` / `onDraw` remplissent des ensembles d'identité à chaque dessin (≈ 1,5 %), `ProgramReflection.set` et
  `SetLayout.binding` parcourent des listes ; dans ege, `DrawWriter.refusal` les parcourt à chaque dessin (≈ 7 % des
  allocations). Des messages construits à l'échec seulement et une comparaison d'identité d'abord les réduiraient pour les deux
  backends (estimé 0,2 à 0,4 ms par image d'une partie) ; non fait ici (hors du lot).
- **Non retenu** : les poignées `static final` du §1.4 (les appels FFM pèsent ≈ 2 % du fil de rendu) ; la mémoire d'état d'une
  passe à l'autre (une centaine d'appels par image). Le coût d'un dessin de `vk-device-check.sh` (R6.5) se lit mal sur un poste
  chargé : 526 ns critique contre 280 normal le 2026-12-14, l'appel `vkCmdDraw` seul 58 contre 35, à l'inverse de R6.5 ; à refaire
  au repos avant d'en tirer quoi que ce soit.

**R6.0, faits (2026-12-04).** GL n'a pas changé (`render-api-check.sh` : 0 px, deux passages) ; deux commits dans gale (le déménagement, puis le reste).

- **`RingAllocator` et `FrameFences`** : `render.gl` → `render`, classes et membres publics, tests déplacés (`RingAllocatorTest`,
  `FrameFencesTest`). Seuls `GlRing` et `GlDevice` les utilisaient ; aucun module hors gale ne les référence.
- **Jumeaux natifs** : `data/apicheck/native/{color,textured}.{vert,frag}`, `depth.frag`, `shadow.frag` (ressources de test, `#version 450`),
  mêmes noms de sorties et de varyings que les hérités. `in_depthMap` est une push constant (`vec2`, std430, 8 o) des deux
  vertex shaders ; `in_tint` (`color.vert`) et `in_reference` (`shadow.frag`) sont le bloc `Draw` du set 2 ; les samplers sont
  le set 1, binding 0. `textured` et `depth` n'ont donc pas de bloc `Draw` (le jeu hérité en avait un, pour `in_depthMap`).
- **Fixtures** : leurs six `.refl.json` sont commis dans `src/test/resources/org/atriasoft/gale/render/shader/apicheck/`
  (`tools/refresh-shader-fixtures.sh` les écrit avec ceux de `litShadow`, qui n'ont pas bougé) ; `ShaderBuildTest` les compare à
  ce que la vraie chaîne produit. `ApiCheckReflections` les lie (`ProgramLinker`) pour le `NullDevice` : `HeadlessApiCheckTest`
  reste sans outil, et les réflexions héritées à la main y sont supprimées (le mode API ne charge plus que du natif).
- **Contrat de `captureWindow`** (`Frame`, `RENDER_API.md` §2) : le consommateur tourne sur le fil GUI, la frame fermée, au plus tard au
  retour du `beginFrame` suivant ; un backend qui livre tard (Vulkan) vide ses captures en attente à l'arrêt du device, avant
  `onDestroy`. GL livre dans le `close()` de la même frame. `ApiCheckRun` ne compte que sur cela (`api-mode.rgba` est écrit au
  verdict, dans `onDestroy`) ; une relecture finale en échec donne maintenant un verdict `FAIL` et un code 1.
- **`ApiGrid(scene, device, facadeInPass, nativeShaders)`** : la grille de `RenderApiCheck` garde ses programmes hérités (référence de
  la façade) ; `ApiCheckApplication` prend les jumeaux. Un `ProgramData` donne à chaque programme ses `UniformData` (bloc `Draw` s'il
  en a un, push constants natives) et les lie après chaque `setPipeline` d'un autre programme (une disposition d'un autre programme
  les délie, §2.7 de `RENDER_API.md`).
- **`ApiCheckRun`** (classe de test, `main`) : le mode API par `Gale.run` sur le backend et la fenêtre des propriétés
  (`-Dgale.backend`, `-Dgale.window` ; GL dans AWT par défaut), trois frames, `captureWindow` sur la dernière, puis `api-mode.rgba`
  (RGBA brut, rangées du haut vers le bas, même format qu'`api.rgba`) et `api-mode.png`. **Une fenêtre AWT termine le processus
  elle-même et `Gale.run` rend la main aussitôt** : le verdict (`api-mode-run: PASS`, code de sortie par `halt`) est donc donné à
  la fin d'`onDestroy` (`ApiCheckApplication` prend un rappel `finished`). `ApiCheckCompare` (`main`) compare deux `.rgba` par
  cellule, avec les cellules à laisser de côté : c'est le point où R6.5 ajoutera les tolérances par cellule.
- **`render-api-check.sh`** : ses vérifications d'avant sont intactes ; **écart avec « inchangé »**, il enchaîne maintenant deux passages
  d'`ApiCheckRun` (`mode1`, `mode2` dans `target/render-api-check`) et exige : `api-mode.rgba` égal à l'`api.rgba` du premier passage
  hors cellule 7 (0 px ; la cellule 7 diffère de 1024 px, le rectangle orange de la façade, que le mode API n'a pas), et les deux
  passages égaux entre eux. Choix : ajouter l'étape au script existant plutôt qu'un second script, qui aurait refait Xvfb et la
  construction des shaders ; R6.5 y ajoutera `--backend vulkan`.
- **Script et arbre de travail** : `render-api-check.sh` et `refresh-shader-fixtures.sh` font `. ../.island/manifest/java-home.sh` : depuis
  un `git worktree` sous `gale/.claude/worktrees/`, il faut un lien `.island` dans `worktrees/` (non commis).

**R6.1, faits (2026-12-04).** Deux commits dans gale : le générateur et les liaisons, puis l'instance, le périphérique et la
vérification. GL n'est pas touché.

- **Générateur** : `VkRegistry` (lecture de `vk.xml` par le DOM, API `vulkan` seule) et `VkBindgen` (sélection, dispositions,
  émission, programme C), ≈ 1 600 lignes dans `src/test/.../render/vk/gen` (estimé ≈ 600). `tools/vk-bindings.sh` les compile
  par `javac`, sans Maven : l'outil tourne même quand les liaisons commises ne compilent plus. `tools/vk-subset.txt` : les 105
  fonctions du §1.1, 7 structures chaînées ou de rappel (`Vulkan12/13Features`, `Vulkan12Properties`, `MemoryBudgetPropertiesEXT`,
  `SemaphoreTypeCreateInfo`, `PipelineRenderingCreateInfo`, `DebugUtilsMessengerCallbackDataEXT`), 6 extensions (`surface`,
  `swapchain`, `debug_utils`, `memory_budget`, `headless_surface`, `portability_enumeration`).
- **Sortie** (`render.vk.ffi`, `vk.xml` 1.4.363) : 110 fichiers, **14 624 lignes** — écart avec les 6-8 k estimées : ≈ 9 lignes
  par membre (commentaire du type C, lecteur, écrivain) et une javadoc par fonction (types C des paramètres). 106 structures, 876
  membres, 843 constantes, contre-vérifiés par `cc` sur les en-têtes du paquet : **0 écart** (tailles, alignements, décalages,
  valeurs, `VK_HEADER_VERSION`).
- **Choix de génération** (précisions du §1.5) : structures `returnedonly` en lecture seule (sauf `sType`, `pNext`) ; `char[N]` lu en
  `String`, `uint8_t[N]` en tranche, autres tableaux par index (`Objects.checkIndex`) ; énumérations : valeurs du cœur 1.0-1.4 et des
  extensions listées, sans alias ; `VkStructureType` réduit aux structures générées ; constantes d'API : celles que le cœur ou une
  extension listée demande (`vk.xml` en a de provisoires, AMDX, absentes de `vulkan.h`). Tables : fonctions du cœur ≤ 1.3 exigées
  (`RenderException` qui les nomme), d'extension facultatives (`hasVkX()`, appel absent : `RenderException`).
- **Écart au §1.4** : les fonctions de périphérique d'une extension d'**instance** (`vkSetDebugUtilsObjectNameEXT`,
  `vkCmd{Begin,End}DebugUtilsLabelEXT`) sont prises par `vkGetInstanceProcAddr(instance)` (trampoline du chargeur), pas par
  `vkGetDeviceProcAddr`, qui ne les doit pas.
- **Fraîcheur** (§1.3, élargie) : `VkBindingsFreshTest` compare l'empreinte (sans `vk.xml`) **et**, quand le `vk.xml` installé a la
  version des liaisons, régénère tout en mémoire et compare à l'octet (sinon ce test est sauté, risque 9). Vérifié en négatif :
  une ligne de la liste ajoutée fait échouer les deux tests.
- **`render.vk`** (FFM seul) : `VulkanLoader` (`libvulkan.so.1`, `vulkan-1.dll`, `libvulkan.1.dylib` puis MoltenVK),
  `VulkanInstance` (1.3, `debug_utils` et `portability_enumeration` quand offertes, couche et messager sous `-Dgale.debug=true`,
  description des GPU en `GpuInfo`), `GpuChoice` / `GpuType` / `GpuFeature` (purs, `GpuChoiceTest`), `VulkanDevice` (fonctionnalités
  exigées et optionnelles présentes, `VK_EXT_memory_budget` si offerte, `VK_KHR_swapchain` avec une surface, file, pool
  `TRANSIENT`, timeline ; attente par pas de `FrameFences.WAIT_STEP_NANOS`, `DeviceLostException` après 10 s), `VkScratch` (§1.5,
  fait dès R6.1), `VkErrors`, `VkDebugMessenger`.
- **Messager** : avertissements et erreurs journalisés avec la pile Java (elle nomme l'appel : `VulkanInstance.create` →
  `vkCreateInstance`), messages d'information de la couche en `debug`, ceux du chargeur (≈ 110 lignes à la création) en `trace`.
  `-Dgale.vk.validationFatal=true` : `raiseIfFatal(appel)` lève la première erreur au retour de l'appel ; `VulkanDevice` l'appelle
  après `vkCreateDevice`, `vkCreateSemaphore` et `vkQueueSubmit2`, R6.2 doit l'appeler après chaque création.
- **Cliquets** : `RenderApiLwjglRatchetTest` couvre bien `render.vk` (et `ffi`), vert ; `BackendSeamRatchetTest` ajouté (§1.7).
- **`vk-device-check.sh`** (`lourd -c`) : instance, choix, capacités, `VulkanDevice`, image 64² RGBA8 effacée en `CLEAR` par
  `vkCmdBeginRendering` puis un rectangle par `vkCmdClearAttachments`, copiée vers un buffer hôte : **octets exacts** (51,102,153,255
  et 255,0,51,102) ; timeline à 1 ; **0 message** de validation, synchronisation comprise (la couche l'annonce :
  `CURRENT-VALIDATION-ENABLED … Synchronization`, vérifié) ; **témoin** : deux copies dans un même buffer sans barrière →
  `SYNC-HAZARD-WRITE-AFTER-WRITE` rapporté (le nom de l'objet y figure) ; 0 message à la destruction. Puis un second passage sans
  debug (aucune couche, `vkCmd*` liées en critique). **Ajout à V6** : ce poste a des couches **implicites** NVIDIA
  (`VK_LAYER_NV_optimus` → `libGLX_nvidia.so.0`, `VK_LAYER_NV_present` → `libnvidia-present.so`), Steam et Mesa : le script pose
  `VK_LOADER_LAYERS_DISABLE=~implicit~` en plus de `VK_DRIVER_FILES` ; le chargeur le dit par 7 avertissements, que la vérification
  seule met de côté.
- **Ce que lavapipe a montré** (Mesa 26.3.1, LLVM 23.1.5, Vulkan 1.4.363, type CPU) : `VK_EXT_headless_surface` offerte par
  l'instance ; `VK_KHR_depth_stencil_resolve` avec `supportedDepthResolveModes` = `SAMPLE_ZERO` seul (donc `depthResolves` =
  `ANY`, `SAMPLE_ZERO`, sans `MIN`/`MAX`) ; *timeline*, rendu dynamique, *synchronization2* ; `shaderSampledImageArrayDynamicIndexing`
  oui (le « à vérifier en R6.1 » du §3.2) ; `fillModeNonSolid`, `wideLines`, `depthBiasClamp`, `samplerAnisotropy` (16) ;
  RGBA8, BGRA8, `X8_D24_UNORM_PACK32` et `D32_SFLOAT` aux usages voulus ; `maxVertexOutputComponents` 128 ;
  `maxPushConstantsSize` 256 (gale en déclare 128) ; 8 sets ; `maxUniformBufferRange` 65536, alignement 16 ;
  `framebufferColor/DepthSampleCounts` = 1, 4 et **8** (le §3.4 disait 4 : `maxSamples` vaudra 8) ; une famille de files
  (graphique, calcul, transfert, *sparse* ; 2 files) ; un tas `DEVICE_LOCAL` de 31 Gio (la mémoire du poste) ; `VK_EXT_memory_budget`.
- **Après relecture (2026-12-04)** : quatre commits de plus. *Fraîcheur* : l'empreinte couvre aussi les sources de `VkBindgen` et
  `VkRegistry`, et `Vk.BINDINGS_CONTENT_HASH` porte le hachage des fichiers commis de `render.vk.ffi` (hors sa propre ligne) que
  le test recalcule sans `vk.xml` : une ligne éditée à la main, ou un générateur modifié sans régénérer, échoue (vérifié en
  négatif, annulé). *Création partielle* : `CleanupStack` détruit dans l'ordre inverse ce qu'un constructeur a fait
  (`VulkanDevice` : périphérique, pool, sémaphore, arène ; `VulkanInstance` : l'instance si le messager échoue) ; `VkDeviceSmoke`
  force un échec après chaque étape (`VulkanDevice(…, failAfter)`, `VulkanInstance.create(…, failAtMessenger)`, visibles du
  seul paquet). *Durée de vie* : `libvulkan` vit dans l'arène globale, chargée une fois par processus (`VulkanLoader.load()`) ;
  `VulkanInstance.close()` refuse, par une `RenderException` qui nomme les périphériques ouverts, tant qu'il en reste
  (`LiveObjects`, testé purement ; l'instance reste utilisable), à fermer d'abord. *Petits points* : structures 1.2/1.3 chaînées
  selon la version du périphérique ; une surface est refusée en nommant R6.7 (`GpuChoice.refuseSurface`, `presents` reste
  `false` : TODO(R6.7)) ; `-Dgale.vk.device` avec un indice démesuré : « aucun périphérique », pas `NumberFormatException` ;
  `VkDeviceSmoke` compte avec `errorCount`/`warningCount` (la liste gardée perd les plus anciens) ; scripts : `MAVEN_OPTS`,
  `vk-device-check.sh` sort 2 sans `libvulkan.so.1` ; versions d'API comparées en nombres dans `VkBindgen`.

**R6.2, faits (2026-12-04).** Trois commits de code dans gale, plus celui-ci : `vkDestroyDevice` lié avant la table des fonctions (trou de R6.1 : une
table qui échouait laissait le périphérique), l'allocateur pur, puis `VkRenderDevice`. GL n'est pas touché (rien de partagé dans
`render` n'a changé).

- **`BlockAllocator`** (pur, `BlockAllocatorTest`, 14 tests) : candidats triés par usage (`MemoryUse` : `GPU` exige rien, préfère
  `DEVICE_LOCAL`, **évite `HOST_VISIBLE`** — précision du §4.1, pour ne pas manger le BAR ; `RING` ; `STAGING` évite
  `DEVICE_LOCAL` ; `READBACK` préfère `HOST_CACHED`), `PROTECTED` et `LAZILY_ALLOCATED` exclus ; pools par (type, linéaire ou
  optimal) ; blocs de 64 Mio (16 Mio avant la relecture, voir « Après relecture »), bornés au huitième du tas ; meilleur ajustement sur toutes les plages
  libres du pool (`TreeSet` par taille, `TreeMap` par décalage), bourrage d'alignement gardé avec l'allocation, fusion des voisines,
  double libération détectée ; dédiée au-delà d'un demi-bloc ; un bloc linéaire d'un type `HOST_VISIBLE | HOST_COHERENT` est mappé.
  Mémoire épuisée (la source rend 0) : blocs vides rendus (tous, pas seulement les réserves), un nouvel essai, puis **le type
  candidat suivant** (écart : le §4.2 ne le disait pas ; c'est le repli de l'anneau du BAR vers l'hôte), journalisé, puis
  `RenderException` qui nomme l'objet, la taille, l'usage, le tas, les octets de gale et le budget. Budget : un avertissement par tas
  chaque fois qu'il passe au-dessus de 90 % (pas de nouveau tant qu'il y reste). `trim()` garde un bloc vide par pool ; `close()` rend tout et compte les fuites.
- **`VkMemory`** : la source Vulkan (`vkAllocateMemory`, `OUT_OF_*_MEMORY` → 0, autres erreurs levées ; un bloc mappé est vu par un
  segment d'une `Arena.ofShared()` à lui, fermée à sa libération : une tranche périmée lève), le budget par la chaîne
  `VkPhysicalDeviceMemoryBudgetPropertiesEXT`, `bindBuffer`/`bindImage`, les buffers hôtes de staging et de relecture.
- **`VkCapabilities`** (pur, `VkCapabilitiesTest`) : le §3.4 tel quel, avec les fonctionnalités de format en tuilage optimal ; un
  format est cible s'il a « attachement + échantillonné » (une cible de profondeur sert aussi d'ombre) ; le premier candidat qui
  les a est pris, sinon le second, **journalisé une fois** à la création du périphérique (`DEPTH24 is D32_SFLOAT … the unit of the
  depth bias differs`), `DEPTH24` reste annoncé. `VkFormats` (pur, `VkFormatsTest`) : formats, aspects, usages, layout de repos,
  états de sampler. `MipFilter.NONE` = `mipmapMode NEAREST`, `minLod 0`, `maxLod 0.25` (l'émulation de `GL_LINEAR`/`GL_NEAREST`
  que donne la spécification).
- **`VkRenderDevice`** : `createBuffer` (`TRANSFER_DST` toujours), `createTexture` (vue d'échantillonnage complète si `SAMPLED`,
  aspect profondeur seul pour un format avec stencil ; vues d'attachement `VulkanTexture.view(niveau, couche)` faites à la demande
  et gardées), `sampler` (cache), `upload`, `destroyLater`/`deferDestruction`, `capabilities()`, `close()`/`abandon()`.
  `beginFrame`/`setWindowSize` lèvent une `RenderException` « not before lot R6.3 », `loadProgram`/`pipeline` « R6.4 »,
  `createResourceSet` « R6.5 ». **Refus ajoutés** à la validation commune : une texture dont le `VkFormat` n'a pas les
  fonctionnalités de ses usages (message : usage, format, bits manquants), un nombre d'échantillons absent des
  `framebuffer…SampleCounts` du format. `raiseIfFatal` après chaque création.
- **Envois hors frame** (§4.4) : un buffer de staging par envoi (pool hôte, rempli tout de suite : le segment de l'appelant peut être
  libéré au retour ; un segment dont l'arène est fermée est refusé), la copie attend dans `VkUploads` avec les **textures neuves**
  (leur image doit quitter `UNDEFINED` : elles passent à leur repos à la soumission suivante, même sans envoi). `VkUploads.record`
  écrit tout dans un command buffer : barrière de tête (globale `ALL_COMMANDS`/`MEMORY_WRITE` → `COPY`/`TRANSFER_WRITE` pour les
  buffers ; par texture, repos ou `UNDEFINED` → `TRANSFER_DST_OPTIMAL`, ou → repos pour une texture neuve sans copie, toute
  l'image), les copies (une barrière `COPY → COPY` quand un même objet est écrit deux fois), barrière de queue
  (`COPY`/`TRANSFER_WRITE` → `ALL_COMMANDS`/`MEMORY_READ|WRITE` ; textures → repos). **Écart** : destination `ALL_COMMANDS` plutôt
  que la liste « sommets, index, blocs, échantillonnage » du §4.4 (une copie ou un attachement peut suivre ; le coût est nul sur
  une file unique entre deux soumissions). Les cibles détruites depuis sont sautées.
- **Layout de repos** (précision du §6) : `GENERAL` pour une texture ni échantillonnée ni cible (copiée seulement).
- **En attendant R6.3** (paquet seulement) : `flushUploads()` soumet ce qui attend par `VulkanDevice.submitAndWaitIdle` (sans
  sémaphore : la timeline ne bouge pas) dans un command buffer réutilisé d'un pool `TRANSIENT` fait au premier envoi ;
  `collectIdle()` tient lieu de collecte du `beginFrame` : envoie, `UploadTracker.frameEnded()`, `vkDeviceWaitIdle`, détruit ce que
  `destroyLater` a mis en file, exécute les `deferDestruction`, `trim()`. Au-delà de 64 Mio en attente, `flushUploads()` est appelé
  de lui-même (§4.4).
- **`close()`** sur le fil de rendu : `vkDeviceWaitIdle`, staging en attente rendus, tous les objets vivants détruits (vues,
  images, buffers), samplers, pool d'envois, `VkMemory.close()` (fuites journalisées), `deferDestruction` exécutées, périphérique
  (et instance si demandé). **Hors du fil de rendu** : comme `abandon()` (aucun appel Vulkan, avertissement), puisque Vulkan ne
  se détruit que d'un fil qui en a le droit.
- **vk-device-check** (lavapipe, deux passages, 0 message de validation avec la synchronisation, du premier objet à la fermeture) :
  capacités affichées (`maxSamples` 8, push 128, bloc 65536, alignement 16, anisotropie 16, toutes les couleurs cibles, les quatre
  profondeurs, résolutions `ANY` + `SAMPLE_ZERO`, `DEPTH24` = `X8_D24_UNORM_PACK32`) ; buffers `STATIC` (1000 o) et `DYNAMIC` (300 o
  à l'offset 100) relus à l'octet, second envoi refusé (règle d'un envoi par frame) ; 10 textures relues à l'octet (RGBA8 13×7,
  R8 5×3, RG8 7×5, BGRA8 9×9, RGBA8_SRGB 6×6, RGBA16F et R32F en valeurs, niveaux 0, 1 et 5 d'une chaîne 32×16, face 3 d'un cube,
  région 2×3 de la couche 2 d'un tableau) ; `DEPTH24` effacée à 1,0 (`0xFFFFFF` sur 24 bits) et `DEPTH32F` à 0,25 par une passe sur
  `view(0, 0)`, relues ; cible MSAA 4 et `DEPTH24_STENCIL8` ; samplers en cache ; 40 Mio dédiés puis rendus ; 48 + 24 Mio d'envois →
  une soumission immédiate ; `destroyLater` d'un autre fil ; **1000 buffers + 1000 textures** (avec leurs envois) faits et
  détruits : pic de 400 allocations, aucun `vkAllocateMemory` de plus (deux blocs de 64 Mio, linéaire et optimal, gardés en
  réserve), puis 0 allocation, 0 octet, 0 objet vivant ; après `close()` : `destroyLater` sans effet, `deferDestruction` refusé,
  `createBuffer` → `IllegalStateException`, 0 `VkDeviceMemory`. Sur lavapipe un seul type de mémoire sert tous les usages : le
  choix par usage n'est vérifié que par les tests purs (mise en page discrète).
- **Après relecture (2026-12-04)** — sept commits de code : types AMD, staging, nombres d'échantillons, abandon, dédiées, layout après soumission, nits. Le lot garde
  ses vérifications (0 message de validation, deux passages) ; les écarts avec ce qui précède :
  - **Types exclus** : `DEVICE_COHERENT_AMD`, `DEVICE_UNCACHED_AMD` et `RDMA_CAPABLE_NV` (bits pris dans les liaisons : extensions
    `VK_AMD_device_coherent_memory` et `VK_NV_external_memory_rdma` ajoutées au sous-ensemble) rejoignent « protégé » et
    « paresseux » : gale n'active jamais `deviceCoherentMemory`, et RADV liste de tels types, qui pouvaient devenir le repli de
    l'anneau. Tests purs avec une liste RADV (6 types) et une liste NVIDIA (un type sans drapeau, le BAR).
  - **Staging** (corrige « blocs de 64 Mio ou 16 Mio ») : les blocs hôte font **64 Mio** comme les autres ; un staging va jusqu'à un
    **bloc entier** en sous-allocation (les autres usages gardent le demi-bloc), seul un envoi plus gros (les 72 Mio d'une
    soumission immédiate) reste dédié. Avant : tout staging au-delà de 8 Mio était un `vkAllocateMemory` + `vkMapMemory` + une
    `Arena.ofShared` + le contraire, par texture 2048² d'un chargement. Une `Arena` par bloc, le bloc gardé par `trim()`. Mesuré :
    20 envois de 16 Mio = 1 `vkAllocateMemory` (pur : 2 blocs, 1 gardé après le trim). Le seuil de soumission (`IMMEDIATE_BYTES`,
    64 Mio) et le bloc vont ensemble : au plus deux blocs en attente, rendus au bloc par la soumission.
  - **Nombres d'échantillons** : `DeviceCapabilities.sampleCounts` (1 et des puissances de deux, **trous permis** : lavapipe 1, 4,
    8), `supportsSamples`, `closestSupportedSamples` (arrondi vers le bas) ; `RenderRules` refuse un autre nombre avec l'ensemble
    et la réponse de l'assistant ; GL déclare toutes les puissances de deux jusqu'à `GL_MAX_SAMPLES`, le nul jusqu'à 8 ; l'ancien
    constructeur (sans l'ensemble) reste. RENDER_API.md §2.1. **Dementia** : `SceneTarget.samples(window, driverMax, cap)` (ligne
    112, appelée ligne 158) doit passer par `caps.closestSupportedSamples(min(window, cap))` : une fenêtre à 2 échantillons donnerait
    2, refusé par lavapipe (1, 4, 8), la création de la cible échouerait et le brouillard serait désactivé ; non modifié ici.
  - **Abandon** (RENDER_API.md §2.1, « Fermer et abandonner ») : `abandon()` et `close()` posent `closed` et marquent les objets
    détruits de n'importe quel fil (drapeaux seulement) ; la destruction réelle (`vkDeviceWaitIdle`, objets, mémoire, pool,
    périphérique, instance si demandée) se fait **sur le fil de rendu seulement** : tout de suite si l'appel y est fait (à la
    différence de GL, où le contexte perdu interdit tout appel ; Vulkan n'en a pas), sinon au prochain `close()` sur ce fil ou à
    défaut au prochain appel du périphérique. `VkUploads` n'est lu que par la destruction (plus de `take()` d'un fil étranger).
    Les `deferDestruction` en attente : exécutées par un `close()`, oubliées par un `abandon()`. Vérifié : abandon puis close = 0
    objet vivant, 0 `VkDeviceMemory`, plus de périphérique ouvert sur l'instance ; 24 abandons d'un autre fil pendant que le fil de
    rendu enregistre des envois : rien de resté. **Reste dû** : `GaleContext` n'appelle que `abandon()` sur une perte de contexte ;
    le fournisseur Vulkan (R6.3) doit faire suivre d'un `close()` sur le fil de rendu si l'abandon est venu d'ailleurs.
  - **Mémoire dédiée** : `vkGet*MemoryRequirements2` et `VkMemoryDedicatedRequirements` (liaisons régénérées : deux fonctions, deux
    structures) ; `requiresDedicatedAllocation` est obéi (`VkMemoryDedicatedAllocateInfo`, quelle que soit la taille),
    `prefersDedicatedAllocation` pour une cible de rendu, avec un bloc en repli quand la mémoire manque. Les `VkDeviceMemory`
    tenus sont comptés contre `maxMemoryAllocationCount` : à la limite ou sur `VK_ERROR_TOO_MANY_OBJECTS`, les blocs vides sont
    rendus et un nouvel essai est fait, puis une `RenderException` qui dit la limite ; un avertissement au-delà de 90 %. lavapipe ne
    demande jamais de dédiée : la vérification force le chemin (`VkMemory.forceDedicated`) sous la couche de validation.
  - **Nits** : `VkUploads.plan` (pur, `VkUploadsPlanTest` : étapes, accès, layouts, aléa entre deux écritures d'un objet) sépare la
    décision de l'écriture, et le layout de repos n'est posé qu'**après** la soumission réussie ; mémoire libérée si
    `raiseIfFatal` lève après `vkAllocateMemory` ; un avertissement par paire de types lors d'un repli (le reste en debug) ;
    `BlockAllocator.close()` rend une libération tardive sans effet.
- **Pour R6.3** : enregistrer `VkUploads.take()` dans le command buffer d'envois de la frame **avant** les passes (textures neuves
  comprises, même créées pendant la frame : une texture créée dans une frame et attachée à une passe de la même frame doit
  avoir quitté `UNDEFINED` avant le `beginPass`, ou la passe la prend depuis `UNDEFINED`) ; rendre les staging de ce lot quand la
  timeline passe la frame ; remplacer `collectIdle()` par la collecte à n + 2 (`Retired.frame` porte déjà `lastBegun`), `trim()`
  au `beginFrame`, `UploadTracker.frameEnded()` à la fin de frame, `deletions.runDue` ; `flushUploads()` ne doit plus être appelé
  dans une frame (soumission immédiate des gros chargements : hors frame seulement) ; `close()` doit encore vider les captures en
  attente (contrat de R6.0).

**R6.3, faits (2026-12-04).** Huit commits de code dans gale, plus celui-ci : la fenêtre headless montre Vulkan
(`VulkanSurface`, `defaultFor`), `GaleContext` (captures avant `onDestroy`, fermeture des abandonnés), la comptabilité pure des
frames, les frames de `VkRenderDevice`, le fournisseur, puis trois corrections après relecture (l'ancien buffer d'un anneau gardé
utilisable dans sa frame, les abandonnés fermés à la fin même sans contexte, une frame gardée entière quand une capture est
refusée). GL n'est pas touché : `gl-device-check.sh` et `render-api-check.sh`
passent (0 px), ege et dementia compilent sur le gale installé.

- **Frames** (§5, comme prévu) : numérotées de 1, deux en vol ; par créneau un pool `TRANSIENT` remis à zéro au `beginFrame` et
  deux command buffers, envois puis passes, soumis ensemble par un `vkQueueSubmit2` qui porte la timeline à l'index de la frame.
  `beginFrame(n)` : `FrameFences.awaitSlot(n)` sur une `TimelineSource` (valeur de la frame n = n, attente n − 2 par pas d'1 s,
  `DeviceLostException` après 10 s, `VulkanDevice.awaitTimeline` = un pas) ; puis la collecte de n − 2 (`FrameQueue`, pure) : ce
  que `destroyLater` a reçu quand n − 2 ou avant était la dernière commencée (la règle de GL), les staging à elles de la frame
  n − 2, ses relectures non lues (lues alors), `deletions.runDue(n, 2)`, `trim()`. `collectIdle()` a disparu (les vérifications
  de R6.2 passent par trois frames vides). `UploadTracker.frameEnded()` par `FrameRules.close()`.
- **Envois** (§4.4) : tout ce qui attend (copies et textures neuves, même créées dans la frame) est enregistré à la fermeture
  dans le command buffer d'envois, soumis avant celui des passes : une passe trouve donc toute texture à son layout de repos.
  Dans une frame, le staging est une tranche de l'**anneau de staging** (8 Mio par frame, ne grandit pas ; au-delà, un buffer à
  lui, rendu deux frames plus tard) ; hors frame, un buffer à lui (comme R6.2) ; `VkUploads.Staging` porte buffer, décalage et
  propriétaire. `flushUploads()` (la soumission immédiate au-delà de 64 Mio) est **refusé dans une frame**.
- **Anneau de la frame** (§4.3) : 4 Mio par frame, doublé jusqu'à 256 Mio (`VkRing.place`, pur) ; l'ancien buffer part par la
  file des destructions (n + 2), utilisable jusque-là comme sous GL (les tranches prises avant la croissance restent valides dans
  leur frame), marqué détruit à sa libération ; ses tranches passent par une `Arena.ofShared()` à lui (`reinterpret` du mappage du bloc), fermée
  à sa destruction : une tranche périmée lève `IllegalStateException` (vérifié). Mémoire `RING` ; alignement 16, ou
  `uniformOffsetAlignment` pour les blocs. Les deux anneaux naissent au premier usage.
- **Fenêtre** (`VkWindow`) : images du périphérique, BGRA8 et `DEPTH24`, `closestSupportedSamples(4)` échantillons (4 sur
  lavapipe), `isWindow()` vrai, faites au premier `frame.window()` ou `captureWindow` (une frame vide ne fait rien), refaites par
  `setWindowSize` (les anciennes par la file des destructions). `destroyLater` refuse les objets du périphérique (fenêtre,
  anneaux). Taille initiale : `VulkanSurface.pixelSize()`.
- **Passes** : `vkCmdBeginRendering` avec `load`/`store`, valeurs d'effacement, résolution couleur `AVERAGE` et profondeur par
  `DepthResolve` (`ANY` → `SAMPLE_ZERO`), `renderArea` converti en Y pour la fenêtre (`VkReadbacks.memoryY`). **Barrières
  larges** (`VkBarriers`) : chaque attachement de son repos à `ATTACHMENT_OPTIMAL` (jamais depuis `UNDEFINED`), retour au repos
  à la fin, `ALL_COMMANDS` / `MEMORY_WRITE` → `ALL_COMMANDS` / `MEMORY_READ|WRITE`. Dans une passe, tout lève « R6.5 » ;
  `copyBuffer`, `copyTexture`, `blit`, `generateMipmaps` lèvent « R6.6 ». **Écart** : les groupes de débogage sont faits ici
  (`vkCmdBeginDebugUtilsLabelEXT` quand l'extension est là), triviaux.
- **Captures** : à la fermeture, résolution de la couleur dans une image mono-échantillon à nous (faite à la première capture ;
  copie directe si la fenêtre n'a qu'un échantillon), copie vers un buffer de relecture, BGRA → RGBA, lignes déjà de haut en
  bas. **Écart** avec « attente de la timeline n à la fermeture » : la livraison est au `beginFrame` suivant (qui attend la
  dernière frame capturée), ou à `flushCaptures()` (nouveau dans `RenderDevice`, sans effet par défaut, appelé par `GaleContext`
  avant `onPause`/`onStop`/`onDestroy`), ou à `close()` ; `abandon()` les jette (`PendingCaptures`, pur : ordre des frames puis des
  consommateurs, un consommateur qui lève n'arrête rien, buffer rendu quoi qu'il arrive). Le contrat de R2.10 le permet, et la
  fermeture n'arrête pas le CPU.
- **Relectures** (`VkTicket`) : copie dans la frame, buffer `READBACK`, lignes d'une cible hors écran retournées sur le CPU ;
  `await()` avant la fermeture de sa frame lève (comme le nul), après : attend la timeline ; fil de rendu seulement (`isReady`
  compris). Une relecture jamais attendue est lue au `beginFrame(n + 2)`, puis rendue. `captureWindow` et `window()` sans
  taille de fenêtre lèvent sans rien garder : la frame est soumise quand même (vérifié).
- **Échec** : une frame dont la soumission échoue attend la file, rend ses staging, jette ses captures et relectures, remet ses
  textures neuves en attente. Une frame fermée par une exception est soumise (la timeline avance).
- **Fermer et abandonner** : `close()` livre les captures et lit les relectures des frames soumises avant de tout détruire (pools
  des créneaux compris) ; `abandon()` les jette. **Écart** avec « le fournisseur fait suivre d'un `close()` » : c'est
  `GaleContext` qui garde les périphériques abandonnés par une perte de contexte et les ferme sur le fil de rendu (au
  périphérique suivant ou à la fin, avec ou sans contexte) ; le fournisseur n'est pas appelé à la fin. Sans effet sur GL et le
  nul. Limites : ce `close()` ne détruit que sur le fil de rendu du périphérique abandonné (ailleurs il journalise, et le
  périphérique reste au processus) ; `flushCaptures()` n'est appelé que si la surface est valide (`hasGlContext`) ; sinon le
  périphérique est abandonné à la fin et ses captures en attente sont perdues.
- **Fournisseur** (`VkBackendProvider`, `vulkan`, priorité 50, `META-INF/services`) : instance et périphérique à lui (fermés avec
  le périphérique de rendu), `-Dgale.debug`, `-Dgale.vk.device` ; une `VkSurfaceKHR` non nulle est refusée jusqu'à R6.7 (sans
  être détruite : aucune fenêtre d'aujourd'hui n'en fait).
  `headless` montre Vulkan, `defaultFor(VULKAN)` faux : `-Dgale.backend=vulkan` sans `-Dgale.window=headless` est refusé avec le
  nom de la fenêtre à demander.
- **vk-device-check** (lavapipe, debug puis sans, 0 message de validation avec la synchronisation) : 5 frames, la timeline à
  chaque index ; `destroyLater` et `deferDestruction` dans la frame n gardés au `beginFrame(n + 1)`, faits au `beginFrame(n + 2)` ;
  anneau 4 → 8 Mio sur une frame de 6 Mio, ancien buffer détruit deux frames plus tard, tranche périmée qui lève ; fenêtre 64×48
  ×4 BGRA8 effacée par une passe, capture RGBA8 à l'octet, non livrée à la fermeture, livrée par le `beginFrame` suivant ; deux
  passes de suite sur la fenêtre ; ordre des captures (deux dans une frame, `flushCaptures`, `close`) ; envois dans une frame
  (anneau, un 4 Mio au-delà de la région avec son buffer rendu à n + 2, une texture créée dans la frame) relus à l'octet, rectangle
  compris ; une cible créée, effacée et relue dans la même frame, une résolution MSAA 4 relue ; abandon d'un autre fil puis
  `close()` du fil de rendu : captures jetées, relecture refusée, rien de resté. Puis **`VkClearRun`** par `Gale.run`, headless,
  `-Dgale.backend=vulkan` : quatre frames effacées, la dernière capturée à l'octet **avant `onDestroy`**, 0 message de l'instance
  à sa destruction.
- **Limite connue** : `VkUploads.plan` saute une texture neuve déjà détruite (sa copie pourrait tourner après sa libération si
  elle a été détruite entre deux frames) ; une texture créée, attachée puis détruite dans la même frame reste donc `UNDEFINED`
  et la barrière de sa passe (depuis le repos) est fausse. À traiter avec le planificateur de R6.5.
- **Pour R6.4** : la disposition de passe de la fenêtre est BGRA8 + `DEPTH24` (ou `D32_SFLOAT`, V8) à
  `closestSupportedSamples(4)` ; un pipeline part avec son programme par la file des destructions (n + 2).
- **Pour R6.5** : `VkFrame.Pass` tient les `PassRules` et les attachements ; le viewport négatif de la fenêtre et la conversion Y
  des rectangles (`VkReadbacks.memoryY`) sont à poser ; `BarrierPlanner` remplace les barrières larges de `recordBegin`/
  `recordEnd` (et peut prendre `UNDEFINED` quand la passe ne charge pas toute l'image) ; les sets d'anneau suivent le buffer
  courant de `frameRing()` (il change quand l'anneau grandit : une variante par buffer) ; les tranches sont des `TransientSlice`
  dont `buffer()` est un `VulkanBuffer` interne.
- **Pour R6.7** : l'acquisition tardive et la présentation vont dans `endFrame` (après `endOpenPass`, avant la soumission) ; la
  résolution vers l'image de la swapchain part de `VkWindow.colorTexture()` ; le fournisseur refuse aujourd'hui une
  `VkSurfaceKHR` sans la détruire (`vkDestroySurfaceKHR` à ajouter, avant l'instance) ; la fenêtre SDL3 sera la fenêtre par
  défaut de Vulkan (`defaultFor`) ; décider si `flushCaptures` dépend de `hasGlContext` pour une surface Vulkan.

- **Après relecture** (2026-12-04, six corrections) :
  - **Fermer en pleine frame** : un `close()` du fil de rendu ou un `abandon()` d'un autre fil pendant qu'une frame est ouverte ne
    détruit plus rien sous elle. `requireUsable` ne fait le démontage que hors frame ; la frame refuse alors tout appel qui
    toucherait une poignée (`requireFrameLive` : `window`, `encoder`, `beginPass`, `transient*`, `captureWindow`, `readback`,
    `pushDebugGroup` lèvent `IllegalStateException`), la fin d'une passe et `popDebugGroup` n'enregistrent plus rien, et
    `Frame.close()` ne soumet pas : il oublie la passe ouverte, fait le démontage reporté (relectures et captures de la frame
    jetées) et ne lève pas. Une frame jamais fermée garde donc le démontage en attente : `GaleContext` ferme la frame ouverte
    avant de fermer le périphérique (voir plus bas). Vérifié par `VkFrameChecks.closedDuringFrame` (abandon d'un autre fil, puis
    `close()` du fil de rendu, une passe ouverte, un groupe, une capture, un anneau : rien ne plante, 0 message de validation,
    rien de resté) ; le test échoue sur l'ancien code.
  - **Échec de la fin de frame** : le lot d'envois est pris dans le chemin d'échec même quand l'erreur vient avant
    `pending.take()` (enregistrement de la capture, `vkEndCommandBuffer`) : les copies en attente d'une tranche de l'anneau de
    staging de la frame sont perdues avec elle, comme les autres, au lieu de survivre jusqu'à la réutilisation de la région à
    n + 2. Une panne forcée (`failNextEndFrame`, réservé aux vérifications) montre 0 envoi en attente après l'échec, puis un envoi
    relu à l'octet. Un démontage avec une frame ouverte journalise les captures de cette frame jetées (comme `abandon`).
  - **`GaleContext.operatingSystemShutdown`** : une frame encore ouverte est fermée (avertissement) avant `flushCaptures`, qui
    refuse de tourner dans une frame ; les captures sont donc livrées avant `onDestroy` (§2.10 de RENDER_API.md). Les
    consommateurs restent sous `msgSystemAsyncLock` (verrou réentrant, fil de rendu, comme ceux que livre `beginFrame` et
    `onDraw`). Sans contexte valide (`hasGlContext` faux) le périphérique est abandonné sans fermer la frame : le démontage
    attend `Frame.close()` de la boucle de rendu.
  - **Relecture de la fenêtre** : sur un périphérique sans multi-échantillonnage, `encoder().readback` de la fenêtre rend du
    **BGRA8** (le `PixelData` le dit : format de la texture lue), alors que `captureWindow` (et GL) rendent du RGBA8 ; documenté
    dans la javadoc de `readback`, pas converti (la règle des descriptions de texture veut le format lu).
  - **`beginFrame` depuis un consommateur de capture** : les captures sont livrées avant la prise de l'indice de la frame ; un
    consommateur qui commencerait une frame aurait le même indice que l'appelant. Il reçoit maintenant une
    `IllegalStateException` (vérifié).

**R6.4, faits (2026-12-04).** Quatre commits dans gale : les liaisons de la *creation feedback*, le réglage neutre du dossier
du cache, les programmes et pipelines de `VkRenderDevice` avec leurs vérifications, et celui-ci. GL n'est pas touché :
`gl-device-check.sh` et `render-api-check.sh` passent (0 px, mode API compris), ege et dementia compilent sur le gale installé.

- **Liaisons** : `VkPipelineCreationFeedbackCreateInfo`, `VkPipelineCreationFeedback` et l'énumération
  `VkPipelineCacheHeaderVersion` ajoutées à `tools/vk-subset.txt` (régénérées, `VkBindingsFreshTest` vert).
- **Programmes** (`VkPipelines.load`, `VulkanProgram`) : natif seulement. Un programme hérité lève une `RenderException`
  « GLSL 400 shader: port it to #version 450 (doc/SHADER_LINT.md), Vulkan loads native shaders only » (« GLSL v + w » si les deux
  étages diffèrent) sans rien créer ; une source `#version 450` sans ses sorties construites est refusée par
  `NativeOutputs.rejectUnbuilt` (le message des autres backends).
  `X.vert.spv` et `X.frag.spv` sont lus et vérifiés (longueur, mots entiers, nombre magique `0x07230203`) avant
  `vkCreateShaderModule` ; une plage de push de plus de 128 o est refusée au chargement.
- **Dispositions** (`VkSetLayoutKey`, `VkLayouts`) : comme le §6. Les sets sont internés par leur contenu Vulkan (binding, type,
  nombre), pas par les membres des blocs : le `Draw` de `litShadow` et celui de `color` sont une même disposition. Une disposition
  de pipeline = toujours trois sets (vide si absent) + 128 o de push `ALL_GRAPHICS`, internée par ses trois clés. Les cinq
  programmes de la vérification font 5 dispositions de sets et 4 de pipeline.
- **Clé d'un `VkPipeline`** (`VkPipelineKey`) : (`VertexLayout`, `Topology`, `PolygonMode`, `BlendState` avec son masque,
  `PassLayout`). **Écart de forme** avec le §6 : le programme n'y est pas, chaque `VulkanProgram` tient la table de ses
  `VkPipeline` (ils meurent avec lui). `PassLayout` = (formats couleur, format profondeur ou null, échantillons), fait par
  `PassLayout.of(RenderPassDesc)` ; `check(capabilities)` refuse un format qui n'est pas une cible ou un nombre d'échantillons
  non pris en charge, avant Vulkan.
- **États dynamiques** (`VkStates.dynamicStates`) : viewport, scissor, constantes de blend, *depth bias* et son activation,
  culling, face avant, test, écriture et fonction de profondeur ; largeur de ligne seulement avec `wideLines` (sinon 1 fixe).
  Les valeurs d'un état sont dans `VulkanPipeline.dynamic()` (`VkDynamicState`) ; `frontFace(window)` inverse la face hors écran
  (la fenêtre seule est retournée, §6 Y). Les valeurs fixes du pipeline pour ces états sont des bouche-trous (culling `NONE`,
  `CCW`, `LESS`) : R6.5 doit tous les poser avant le premier dessin d'une passe.
- **Pipelines de l'API** (`VulkanPipeline`) : en cache par `PipelineState` comme GL (même objet, premier label gardé), sans
  appel Vulkan ; deux états qui ne diffèrent que par des états dynamiques sont deux `Pipeline` mais un seul `VkPipeline` par
  disposition. `VkPipelines.specialise(pipeline, passLayout)` fait ou retrouve le `VkPipeline` ; il appelle
  `requireFrameLive`. `destroyLater(programme)` détruit tout de suite ses pipelines de l'API (retirés du cache), ses
  `VkPipeline` et modules partent avec lui à n + 2 ; `destroyLater(pipeline)` ne détruit aucun `VkPipeline`.
- **Création** : rendu dynamique (`VkPipelineRenderingCreateInfo`, formats par `vkFormat`, stencil `UNDEFINED` : `VkFrame` ne
  lie que `pDepthAttachment`), multi-échantillonnage de la passe, un même blend sur chaque couleur, *creation feedback* chaînée
  (durée au journal en `DEBUG`, compteurs `compiled`, `cacheHits`, `feedbacks`). Sur lavapipe : 10,7 ms pour le premier
  `litShadow`, ≈ 1,5 ms ensuite, ≈ 0,1 ms pour les programmes d'`apicheck`.
- **Cache disque** (V4, `PipelineCacheFiles` pur, `VkPipelineCache`) : dossier = `-Dgale.vk.pipelineCache` (`off` en toute
  casse : aucun `VkPipelineCache` ; sinon un chemin), puis le dossier de l'application, puis celui de la plateforme (Linux
  `$XDG_CACHE_HOME` s'il est absolu, sinon `~/.cache` ; Windows `%LOCALAPPDATA%`, sinon `home\AppData\Local` ; macOS
  `~/Library/Caches` ; suivi de `atriasoft/gale/vulkan` ; sans home, pas de cache). Fichier `<pipelineCacheUUID en hex>.bin`.
  Ouvert au premier `VkPipeline` ; un fichier de plus de 64 Mio, illisible ou dont l'en-tête (taille, version 1, fabricant,
  périphérique, UUID, petit-boutiste) ne va pas est ignoré (journal `INFO`) puis réécrit. Écrit à la fin d'une image quand 64 créations se sont faites (voir « Après relecture » : jadis sur le
  fil de rendu, un à-coup) et au `close()`, pas à l'`abandon()` ; fichier temporaire du même dossier puis renommage atomique
  (repli non atomique), 64 Mio au plus ; un échec d'écriture est un avertissement.
- **Réglage de l'application** (écart de forme : le §6 disait « `Gale` / options de lancement ») :
  `org.atriasoft.gale.render.RenderSettings.setPipelineCacheDirectory(Path)`, neutre, et `Gale.setPipelineCacheDirectory(Path)`
  qui y renvoie, à appeler avant `Gale.run` ; GL et le nul l'ignorent ; la propriété gagne (RUNTIME.md).
- **Ce que lavapipe montre** : son `pipelineCacheUUID` est la version de Mesa en ASCII (`26.3.1-arch1.3aa`), ses données de
  cache sont **l'en-tête seul (32 o)** et sa *feedback* ne porte que `VALID`, jamais `APPLICATION_PIPELINE_CACHE_HIT` : le
  second passage ne peut donc pas compter des pipelines venus du cache. La vérification montre à la place : fichier écrit au
  `close()` (en-tête valide), relu en entier par un second périphérique (`loadedBytes` = taille du fichier), le fichier d'un
  autre fabricant ignoré puis réécrit et relu, une écriture à la 64ᵉ création (aucune à la 63ᵉ, aucun fichier temporaire
  resté), `off` qui n'écrit rien même quand l'application donne un dossier. Si un pilote compte des succès, ils doivent l'être
  tous (10 sur 10) au second passage.
- **vk-device-check** : construit les shaders natifs des ressources de test dans `$OUT/shaders` (comme `gl-device-check.sh` :
  `glslc` et `spirv-cross` sont donc requis), passe `-Dgale.vk.pipelineCache=off` aux deux java ; `VkPipelineChecks` : les cinq
  programmes (10 modules, 5 + 4 dispositions), programme hérité refusé, deux dispositions de passe (fenêtre BGRA8 + `DEPTH24`
  ×4, cible `RGBA16F` + `DEPTH32F` ×1) : 10 `VkPipeline`, les mêmes au second appel, partagés par une variante dynamique, un de
  plus pour un autre blend, 64 échantillons refusés ; variété d'états (`TRIANGLE_FAN`, `LINE` si `wireframe`, largeur 2
  si `wideLines`, *depth bias*, masque RGB) ; destruction avec le programme à n + 2 ; le cache ci-dessus ; 0 message de
  validation (synchronisation comprise), debug puis sans. La vérification R6.2 des « lots suivants » n'attend plus « R6.4 ».
- **Tests purs** (`mvn test`) : `VkPipelineKeyTest` (clé sans les états dynamiques, ce qui fait une autre clé, valeurs
  dynamiques, `PassLayout`), `VkStatesTest` (tables, états dynamiques, clés de sets des fixtures, contrôle SPIR-V),
  `PipelineCacheFilesTest` (dossier par OS et environnement, préséance, nom, en-tête).
- **Pour R6.5** : au premier dessin d'un pipeline dans une passe, `pipelines().specialise(pipeline, PassLayout.of(desc))` (la
  fenêtre : `WINDOW_FORMAT` + `DEPTH24` à `closestSupportedSamples(WINDOW_SAMPLES)`) ; poser les états dynamiques par
  différence depuis `VulkanPipeline.dynamic()`, `frontFace(isWindow)`, la largeur de ligne seulement avec `wideLines` ; comparer
  les dispositions de sets par `ProgramLayout.set(i)` (poignées internées) pour la re-liaison, la plage de push est la même
  partout ; `ProgramLayout.handle()` est le `VkPipelineLayout` de `vkCmdBindDescriptorSets`/`vkCmdPushConstants`. Une passe
  sur une `DEPTH24_STENCIL8` devra lier aussi `pStencilAttachment` et mettre le format stencil dans la clé, ou garder les deux à
  `UNDEFINED` pour le stencil.
- **Après relecture** (2026-12-04, huit commits) :
  - *Création du cache* : si `vkCreatePipelineCache` échoue (mémoire, données bien entêtées que le pilote refuse), `VkPipelineCache.open`
    le dit une fois (`WARN`), refait un cache sans les données, sinon tourne sans cache (poignée nulle, valable pour
    `vkCreateGraphicsPipelines`) ; plus d'exception au premier dessin. `DeviceLostException` passe. Vérifié par un échec forcé
    (`failNextCreations`) : une fois, les données sont écartées et le fichier réécrit ; deux fois, pas de cache ; 10 pipelines faits, une ligne de journal.
  - *Écriture hors passe* : créer le 64ᵉ pipeline ne fait plus que compter. À la fin de `VkRenderDevice.endFrame`, après la soumission,
    `VkPipelineCache.endOfFrame` copie les données (fil de rendu) quand 64 pipelines ont été faits depuis la dernière écriture, et un
    fil démon écrit le fichier (une écriture à la fois, la dernière donnée en attente gagne, renommage atomique gardé) ; `close()`
    attend ce fil puis écrit de façon synchrone. Vérifié : rien d'écrit par la 64ᵉ ni la 65ᵉ création, une écriture à la fin de l'image
    suivante, aucune à l'image d'après.
  - *Blend et formats* : `DeviceCapabilities.blendableFormats` (nouvelle composante, `supportsBlend(format)`) : Vulkan = les cibles dont les
    caractéristiques ont `COLOR_ATTACHMENT_BLEND` ; GL et nul = toutes les cibles couleur (il n'y a pas de format entier). Les anciens
    constructeurs à dix-sept et dix-huit composantes restent (blendables = cibles couleur). `RenderRules.checkBlendTarget` refuse, par
    une `RenderException` qui nomme le format et la sortie (`BlendState.OPAQUE` ou une autre cible), un pipeline qui mélange dans une cible
    non blendable : à `PassRules.setPipeline` (tous les backends) et à `PassLayout.check(caps, blend, label)` de la spécialisation.
  - *Signe des entrées entières* : `checkPipeline` compare aussi le signe (`VertexFormat.isUnsigned`, `UniformType.isUnsigned`) : `INT*` ne
    nourrit que `int` et `ivecN`, `UINT` que `uint` ; Vulkan refusait la création sinon. Règle commune plus stricte : aucun module
    (ege, dementia, eMapRender, eMapFactory*, loader3d) n'a d'attribut ni d'entrée entière, seule la façade (`VertexArray`) en fait.
  - *Dossier invalide* : `PipelineCacheFiles.path` attrape `InvalidPathException` (une propriété avec un NUL, par exemple) : dit une
    fois, cache éteint, le périphérique démarre.
  - *Petits restes* : les `<uuid>.bin*.tmp` de plus d'une heure sont supprimés à l'ouverture du cache ; `vk-device-check.sh` prend
    `-Dgale.glslc=` / `-Dgale.spirvcross=` (arguments) ou `GALE_GLSLC` / `GALE_SPIRVCROSS` (environnement) ; la clé d'une passe sans
    couleur (profondeur seule) porte `BlendState.OPAQUE` quel que soit l'état.
  - Tests purs ajoutés : `BlendTargetTest`, `VertexSignednessTest`, `VkCapabilitiesTest` (blendables), `VkPipelineKeyTest` (blend refusé,
    clé sans couleur), `PipelineCacheFilesTest` (chemin invalide, fichiers périmés).

**R6.5, faits (2026-12-04).** Trois commits de code dans gale, plus celui-ci : la correction du cas limite de R6.3, les passes
qui dessinent, puis `render-api-check.sh --backend vulkan`. GL n'a pas changé (`gl-device-check.sh` : 25 PASS ;
`render-api-check.sh` : 0 px deux passages, mode API 0 px hors cellule 7) ; ni l'API ni les règles communes ne bougent (ege et
dementia n'avaient pas à être recompilés).

- **La passe** (`VkPass`, sortie de `VkFrame.Pass`) : les `PassRules` d'abord, puis, au dessin, par différence avec ce que la
  passe a enregistré (rien n'est supposé d'une passe à l'autre) : `specialise(pipeline, PassLayout.of(desc))` au premier dessin
  du pipeline dans la passe (mémo par passe), `vkCmdBindPipeline` si la poignée change ; tous les états dynamiques avant le
  premier dessin, puis ceux qui changent (`frontFace(window)`, la largeur de ligne seulement avec `wideLines`, le *clamp* du
  biais à 0 sans `depthBiasClamp`) ; viewport, scissor et constantes de blend demandés depuis le dessin d'avant ; tampons de
  sommets par suite de liaisons changées, tampon d'index (UINT16/32) s'il change ; sets ; push constants par
  `takePendingPushConstants` (0..taille arrondie à 4, `ALL_GRAPHICS`, copiées dans une mémoire native du périphérique). Les
  petits tableaux des commandes (`VkPass.Scratch`, un par périphérique, `Arena.ofAuto`) sont écrits en place. Chaque méthode
  de la passe appelle `requireFrameLive` en premier : la vérification R6.3 « tout appel refusé » passe par là (elle comptait
  sur l'`IllegalStateException` de `notYet`).
- **Barrières** : `BarrierPlanner`, pur, générique sur la clé d'image (testé avec des chaînes). Rôles `COLOR`, `DEPTH`,
  `COLOR_RESOLVE`, `DEPTH_RESOLVE`. Côté repos, les étages de ce qui peut toucher l'image à son layout de repos :
  `READ_ONLY_OPTIMAL` = shaders de sommets et de fragments, copies et blits (lecture échantillonnée, lecture de transfert) ;
  `ATTACHMENT_OPTIMAL` = la passe suivante (sortie couleur ; tests de fragments **et** sortie couleur pour une profondeur, que sa
  résolution lit à la sortie couleur), copies et blits ; `GENERAL` = copies et blits (lecture et écriture) ; autre = tout. Début
  de passe : depuis les étages de repos, accès source vide (les écritures ont été rendues disponibles par la fin d'avant), vers
  le rôle ; fin : les écritures du rôle vers le repos. Résolutions (couleur et profondeur) à la sortie couleur, comme le dit la
  spécification ; une résolution de profondeur ajoute les étages et accès de profondeur. Relectures : repos → `TRANSFER_SRC` →
  repos, plus la barrière hôte ; la passe de résolution de la capture passe par le même plan. Les envois (`VkUploads`, leur
  command buffer avant les passes) restent larges (`ALL_COMMANDS` → `COPY` → `ALL_COMMANDS`). **Écart** avec le §6 : un
  attachement part d'`UNDEFINED` quand la passe ne le charge pas **et** que son aire couvre toute la vue (une aire partielle
  garde le reste), une cible de résolution quand l'aire la couvre.
- **Cas limite de R6.3, corrigé** (commit à part) : `VulkanObject.retiredAt` (la frame commencée au `destroyLater`) et
  `VkUploads.plan(batch, frame)` : le plan des envois soumis avec une frame garde ce qui a été détruit pendant qu'elle était
  ouverte (cela vit jusqu'à n + 2) et saute ce qui l'a été avant ; hors frame, tout objet détruit est sauté comme avant. Une
  texture faite, attachée et détruite dans la frame arrive donc au repos avant ses passes. Contre-épreuve : sans le correctif,
  la vérification lève `VUID-vkCmdDraw-None-09600` (la passe attend `READ_ONLY_OPTIMAL`, l'image est `UNDEFINED`) sur la
  texture chargée ; la texture effacée en entier, elle, part d'`UNDEFINED` grâce au plan des barrières.
- **Y** : `VkRects`, pur : viewport de la fenêtre `(x, H − y, w, −h)`, hors écran tel quel ; scissor et rectangles d'effacement
  **coupés à l'aire de la passe** (Vulkan l'exige ; écart avec GL, où un effacement hors de l'aire écrit quand même) puis mis aux
  lignes de la mémoire pour la fenêtre ; un rectangle vide donne un scissor vide (rien n'est dessiné, comme GL) et un
  effacement qui n'enregistre rien. `vkCmdClearAttachments` ignore masques et scissor, comme les effacements de GL.
- **Sets** : `VkDescriptors` : pools durables de 256 sets (`FREE_DESCRIPTOR_SET` ; 256 blocs dynamiques, 256 blocs, 2048
  textures), essai dans le dernier pool puis dans les plus anciens (sets libérés depuis), puis un nouveau ; noms de débogage.
  `VulkanResourceSet` : sans bloc d'anneau, un set écrit à la création ; avec un bloc d'anneau en liaison 0 (View, Draw), une
  **variante par buffer de l'anneau de frame**, faite au premier dessin qui y copie son bloc (le buffer est choisi par la
  tranche que rend `RingBlockCache`, un par frame, même règle que GL), le décalage dynamique étant celui de la tranche ; les
  variantes d'un buffer détruit sont libérées à la variante suivante ou avec le set. **Set 2 seul** (`setDrawUniforms`) : un set
  du périphérique par (disposition, buffer d'anneau, taille du bloc), libéré par le `beginFrame` qui détruit le buffer. Un set 2
  qui porte plus que son bloc Draw refuse `setDrawUniforms` (`IllegalArgumentException`, de `PassRules`).
- **Re-liaison** : à partir du plus petit set dont la poignée ou le décalage change, ou dont la disposition de liaison n'est plus
  compatible (dispositions de sets égales jusqu'à lui : `VkPass.compatible`), tous les sets suivants que le programme utilise
  sont reliés (un appel par suite), les autres oubliés. Plus simple que la règle exacte de perturbation ; un changement du set 1
  relie le 2 dans le même appel.
- **Coût d'un dessin** (§1.4 ; lavapipe, 20 000 dessins dans une passe, meilleur de six, deux passages) : push constants changées
  puis dessin **113–117 ns** en critique contre **131–145 ns** normal ; dessin seul sans changement 69–71 ns contre 67–69 ;
  `vkCmdDraw` seul 6–7 ns contre 8–9. Le lien critique gagne 2 à 3 ns par appel descendant, soit 15 à 30 ns quand un dessin en
  fait plusieurs ; le reste est Java (`PassRules`, une soixantaine de ns) et le pilote, qui sur lavapipe enregistre dans sa
  propre liste (chiffres d'un pilote CPU, à refaire sur un vrai GPU). Un premier essai mesurait le critique d'abord, sans
  préchauffage : 1064 ns contre 153 (le JIT, sans doute) ; la mesure alterne donc critique et normal, deux fois chacun.
- **`render-api-check.sh --backend vulkan`** : après la partie GL (inchangée), le mode API sur lavapipe sans fenêtre
  (`-Dgale.window=headless`), debug puis sans, comparé au mode API GL (`mode1/api-mode.rgba`, toutes cellules) ; les deux
  passages Vulkan donnent les mêmes octets. **Égales au pixel** : cellules 0, 1, 2, 5, 6, 7, 8, 9 (les écarts attendus au §8.2
  sur la MSAA, le *depth bias* et la relecture ne se produisent pas). **Tolérances écrites dans le script** (`ApiCheckCompare`
  prend `N`, `N:pixels`, `N:pixels:écart` et `N:rgb`, et dit l'écart le plus grand de chaque cellule) :
  - cellule 3, fil de fer, `3:300:128` (mesuré : 284 px, écart 128 au plus) : la fenêtre Vulkan a 4 échantillons
    (`WINDOW_SAMPLES`), celle de GL sous Xvfb un seul ; les lignes y sont couvertes en partie, puis moyennées ;
  - cellule 4, mélange alpha, `4:rgb` : la fenêtre GL de Xvfb n'a pas de bits d'alpha (elle lit 255), la fenêtre Vulkan BGRA8
    garde l'alpha qu'écrit le mélange (191) ; rouge, vert et bleu sont égaux.
  **Validation** : 0 message de l'instance à sa destruction (synchronisation comprise), sauf trois avertissements
  `Undefined-Value-ShaderOutputNotConsumed-DynamicRendering` (un par frame) qu'`ApiCheckRun` met de côté en les comptant : la
  passe d'ombre de la grille dessine avec le programme couleur dans une cible de profondeur seule, ce que l'API permet (la
  couleur est jetée, comme en GL). Les ombres d'ege ne sont pas concernées (`depthPass.frag` n'a pas de sortie).
  `ApiCheckRun` donne son verdict, sans fenêtre, une fois `Gale.run` revenu (périphérique fermé), et lit la validation par
  `VkValidationWatch` (test, paquet `render.vk`).
- **vk-device-check** : `VkPassChecks` : les mêmes dessins dans une cible 64² et dans la fenêtre 64×48 ×4, relus au pixel
  (face arrière éliminée dans les deux, viewport, scissor, rectangle effacé, UINT16, UINT32 avec un sommet de base) ; les sets
  (variante d'un set à bloc d'anneau quand l'anneau grandit dans la frame, bloc Draw seul avant et après, set durable de
  texture, set 2 relié après un pipeline d'une autre disposition ; 5 sets, puis 1 deux frames après les `destroyLater` et la
  destruction de l'ancien buffer) ; le cas limite (effacée, chargée couleur et profondeur, détruites dans la frame) ; le coût
  d'un dessin (sans debug). La vérification R6.2 des « lots suivants » n'attend plus « R6.5 ». 0 message de validation.
- **Tests purs** (`mvn test`) : `BarrierPlannerTest` (7 : repos et rôles, `UNDEFINED` et cas limite, MSAA et résolutions,
  relecture), `VkRectsTest` (5 : viewport retourné, scissor de la cellule 4, aire, vide), `VkPassSetsTest` (3 : compatibilité),
  `VkUploadsPlanTest` (+1 : la frame de destruction).
- **Pour R6.6** : les copies, blits et mips ajoutent au planificateur leurs barrières (repos → `TRANSFER_DST`, source et cible
  d'un blit, niveau par niveau pour les mips) ; les étages de repos comptent déjà `COPY` et `BLIT`. Les envois pourraient passer
  par lui aussi. `beforeCopyOut`/`afterCopyOut` sont le modèle. Les sets et pools ont déjà leurs noms de débogage.
- **Pour R6.7** : l'image de la swapchain a besoin d'un rôle ou d'une barrière de plus (repos → `PRESENT_SRC_KHR` à la fin de la
  frame, retour à l'acquisition) ; le retournement de la fenêtre reste (mémoire de haut en bas). La capture garde l'alpha de la
  fenêtre (cellule 4 ci-dessus) : une swapchain en `compositeAlpha` opaque l'ignore, il faudra choisir si `captureWindow` met
  255. Une piste hors lot : pour une disposition de passe sans couleur, un pipeline sans étage de fragments quand le SPIR-V
  n'écrit que des sorties de couleur (ni `discard` ni `FragDepth`) éviterait l'avertissement ci-dessus et du travail.

- **Après relecture (2026-12-04).** Sept corrections, un commit chacune, gale seul :
  - **Set 2 seul** : `PassRules.setDrawUniforms` (pipeline connu) et `checkDrawState` (au dessin) refusent un set 2 qui porte plus
    que son bloc Draw, `IllegalArgumentException` « holds more than its Draw block », sur GL, nul et Vulkan (avant : Vulkan
    seul, `IllegalStateException` ; ce que dit la ligne « GL ne le peut pas non plus » plus haut n'était pas vrai de GL, qui
    l'acceptait). L'assert de `VkDescriptors.drawSet` reste en filet. Appelants : `sky.frag:15`, `fogComposite.frag:22`,
    `apicheck/color.vert`, `shadow.frag`, `litShadow.frag` n'ont que Draw en set 2. Test pur `PassRulesDrawAloneTest`.
  - **0 message de validation, sans filtre** : la passe d'ombre de la grille dessine avec `color.vert` + `depthOnly.frag`
    (jumeau de `depthPass.frag` d'ege, sans sortie de couleur ; natif et hérité, empreinte de réflexion régénérée par
    `refresh-shader-fixtures.sh`) ; `ApiCheckRun` n'écarte plus rien. La grille GL reste à 0 px (mêmes sommets, même profondeur).
  - **Cellule 3 exacte** : `-Dgale.vk.windowSamples=N` (défaut 4 ; réglage d'essai, `VkRenderDevice.WINDOW_SAMPLES_PROPERTY`,
    doc/RUNTIME.md) ; le script lance le mode API Vulkan avec 1 échantillon (celui de la fenêtre GL de Xvfb), debug puis sans,
    contre GL au pixel (seule la cellule 4 garde une règle), puis avec 4 (debug et sans donnent les mêmes octets ; comparé au passage à
    1 échantillon avec `3:260:128`, mesuré 249 px, écart 128). L'écart « 4 échantillons » de 284 px n'était qu'une partie du
    constat : à 1 échantillon, 94 px de la cellule 3 différaient encore, la **base horizontale du triangle** : à `y = -0.75` elle
    tombe pile entre deux rangées (8,0 px) et llvmpipe (GL) et lavapipe départagent l'égalité de l'autre côté. La grille la
    remonte de 0,32 px (`-0.74`, `Scene.C3_WIRE`, les deux grilles) : plus d'égalité à départager, 0 px.
  - **Cellule 4, l'alpha** : règle `4:blend` d'`ApiCheckCompare` : rouge, vert, bleu égaux à GL, et l'alpha attendu de la
    définition de la grille (`RenderApiCheck.C4_BLENDED_ALPHA` = 0,5 × 0,5 + (1 − 0,5) = 0,75 → **191** dans le rectangle de
    scissor mélangé, 255 ailleurs dans la cellule). Mesuré : 0 pixel faux.
  - **Zone de la passe** : `PassRules.setScissor`, `clearColor` et `clearDepth` refusent un rectangle hors de la zone de la passe
    (`RenderPassDesc.area`, les attachements sinon) sur tous les backends : GL écrivait hors zone, Vulkan coupait. Appelants :
    seul `ege` `ViewPass` pose un scissor (sa zone même, bornée à la cible) ; aucun module n'appelle `clearColor`/`clearDepth`
    de l'API avec un rectangle. `VkRects.inArea` reste en filet.
  - **Variantes d'un set à anneau** : `VkDescriptors.collect` (appelé par le `beginFrame` qui détruit l'ancien buffer d'anneau)
    libère aussi les variantes des `VulkanResourceSet` qui en ont (registre `ringSets`, rempli à la première variante, vidé à
    `release`) ; `VkPassChecks` le vérifie (1 variante, 1 set Draw, 3 sets une fois l'ancien anneau détruit, le set encore vivant).
  - **Re-liaison** : `VkPass.firstToBind` (pure, sans allocation) donne le plus petit set à relier ; `VkPassSetsTest` (+2). Le
    reste d'`applySets` (choix des poignées par l'anneau et les sets, remplissage de la mémoire native, `vkCmdBindDescriptorSets`)
    n'est pas séparé : il demanderait un objet par dessin, ce que la mesure du coût d'un dessin interdit ; `VkPassChecks` le
    couvre sur le vrai (cinq colonnes de sets).
  Vérifié : `gl-device-check.sh` 25 PASS, `vk-device-check.sh`, `render-api-check.sh` (GL 0 px) et `--backend vulkan`
  (1 échantillon : toutes les cellules au pixel hors l'alpha de la cellule 4, qui vaut 191/255 ; 0 message de validation, debug
  et sans) ; gale installé, ege, dementia, eMapFactory, eMapFactoryZeroK compilent ; `dementia/tools/reference-images.sh compare`
  `REF_MAX_PIXELS=0 REF_FUZZ=0` : 6 scènes, 0 px.

**R6.6, faits (2026-12-04).** Trois commits de code dans gale, plus celui-ci : les règles et capacités communes, les copies de Vulkan avec leurs
barrières, les noms. GL n'a pas changé de comportement (`gl-device-check.sh` : 27 PASS, les 25 d'avant et les 2 du lot ;
`render-api-check.sh --backend vulkan` : GL à 0 px deux passages, Vulkan comme avant) ; gale installé, ege, dementia, eMapFactory,
eMapFactoryZeroK compilent (`-o`), sans modification : aucun appel de l'API aux copies, blits ou mips dans ces modules (seul un
enrobage de test d'ege, `TestEngineShadowPass`, les relaie).

- **Capacités** (`DeviceCapabilities`, trois ensembles de plus) : `blitSourceFormats`, `blitTargetFormats` (`FORMAT_FEATURE_BLIT_SRC`/`_DST`),
  `linearFilterFormats` (`SAMPLED_IMAGE_FILTER_LINEAR`), calculés par `VkCapabilities` des caractéristiques déjà lues ; GL les déclare
  lui-même (tous les formats, filtre linéaire des formats couleur), le nul par le constructeur à dix-neuf composantes. `supportsBlit(de, vers,
  filtre)` (jamais `LINEAR` sur une profondeur) et `supportsMipmaps(format)`. Lavapipe : tous les formats de l'API blittent et filtrent, sauf
  ce que `VkCapabilitiesTest` fait varier ; les constructeurs plus courts restent (ege et dementia en font dans leurs tests).
- **Règles communes** (`FrameRules`, messages qui nomment le format et le backend, sur GL, nul et Vulkan) : `blit` refuse un format source ou cible
  non blittable, un `LINEAR` sans filtre (« use NEAREST »), la profondeur n'étant déjà permise qu'entre formats égaux en `NEAREST` ;
  `generateMipmaps` refuse un format sans chaîne ; **la fenêtre n'est ni source ni cible** d'une copie ou d'un blit (GL l'acceptait ;
  mémoire à l'envers sous Vulkan et source seulement sans multi-échantillonnage ; `captureWindow` et `readback` restent ; **cible d'un blit
  permise ensuite, voir « Après relecture »**) ; **deux rectangles qui
  se touchent dans une même sous-ressource** sont refusés (GL en acceptait une partie). Rien dans le code des autres modules ne tombe sous
  ces refus (grep de `generateMipmaps`, `.blit(`, `copyTexture`, `copyBuffer` dans ege, dementia, eMapRender, loader3d, ewol : aucun appel).
- **`UploadTracker` suit les copies** (écart de lot, non prévu au plan) : Vulkan joue les envois d'une frame avant ses commandes, GL à l'appel ;
  un `upload` suivant, dans la même frame, une copie, un blit ou une chaîne qui lit ou écrit ce buffer (en entier) ou ces texels (par
  rectangle, niveau et couche) donnerait deux résultats. Il était refusé (`IllegalStateException`, « already copied from or to in this
  frame ») ; **il est enregistré à sa place depuis la relecture** (voir « Après relecture »). Un envoi avant la copie, le cas courant (niveau 0 puis `generateMipmaps`), marche et se voit de la copie des deux côtés.
- **`BarrierPlanner`** (pur) : `beforeTransfer`/`afterTransfer` (copie ou blit : source de son repos à `TRANSFER_SRC_OPTIMAL`, cible à
  `TRANSFER_DST_OPTIMAL` en gardant son contenu, retour au repos avec les écritures rendues disponibles ; étage `COPY` ou `BLIT` ; une même
  sous-ressource source et cible, rectangles à l'écart, passe en `GENERAL`), `beforeMips`/`afterMipBlit` (par couche : niveau 0 du repos à
  `TRANSFER_SRC`, les autres depuis `UNDEFINED` à `TRANSFER_DST` ; après le blit du niveau n : n − 1 revient au repos, n devient source du
  suivant, ou revient au repos s'il est le dernier ; deux barrières par niveau, un `vkCmdPipelineBarrier2`), `beforeBufferCopy`/
  `afterBufferCopy` (une barrière mémoire globale : lecteurs de tampons de la frame et des frames en vol, copies et envois d'avant → `COPY` ;
  `COPY` → sommets, index, blocs, copies). `VkTransfers` (non pur) enregistre autour des `vkCmd*` ; `VkFrame.Encoder` appelle les règles,
  puis `requireFrameLive`, puis lui.
- **Détails de Vulkan** : une copie prend tous les aspects du format (profondeur et stencil), un blit seulement celui de profondeur ou de
  couleur (le masque du blit de GL) ; les rectangles ne sont pas retournés (une cible hors écran a la mémoire de GL) ; les mips ne retournent
  rien ; une chaîne de tableau ou de cube va couche par couche ; les niveaux 1 et suivants partent d'`UNDEFINED` (la chaîne les réécrit).
- **Noms** : les objets de l'API étaient déjà nommés (buffers, images, vues, échantillonneurs, sets, pipelines, modules) ; s'y ajoutent les
  deux tampons de commandes de chaque créneau (`gale frame slot N uploads|passes`). `VkDebugMessenger` ajoute aux messages les groupes de
  débogage ouverts dans le tampon (« [in debug group a > b] »). La couche de validation, elle, cite déjà le nom des objets (`VkBuffer
  0x..[nom]`) et, pour un aléa de synchronisation, le groupe (`[a::b]`) ; **elle ne cite pas** le nom du tampon de commandes dans ces
  messages (non vérifié pour les autres).
- **Vérifications** : `TransferScenarios` (test, API seule) tourne **à l'identique sous GL** (`GlDeviceSmoke`, Xvfb et llvmpipe) **et sous
  Vulkan** (`VkTransferChecks`, lavapipe) et compare ce que chacun relit à des nombres calculés en Java (`MipReference`, boîte 2 × 2) :
  la comparaison à GL est donc faite par ces nombres, et non par deux processus. Damier 64² de cases de 8 (7 niveaux), tableau de 3 couches
  32 × 16 (deux couleurs par couche, 6 niveaux), 40 × 24 d'une couleur (5 × 3 puis 2 × 1 : tailles impaires), copies de texture dans
  les trois repos (échantillonnée, cible, copiée seule) dont une copie dans la même texture, entre couches et entre niveaux, blits
  `NEAREST` de même taille, doublé et 4 pour 1 sur des blocs égaux (ce que choisit le backend ne compte pas), `LINEAR` 2 pour 1, d'un
  rectangle de la source et dans un rectangle de la cible. **Tolérance** : zéro quand la moyenne de 2 × 2 est entière (niveaux où les
  cases sont plus larges qu'un texel : exacts partout), une unité de 8 bits quand elle tombe entre deux entiers (255 et 0 donnent 127,5 :
  un backend arrondit vers l'un ou l'autre, ou passe par un flottant). **Mesuré, GL et Vulkan identiques** : écart 0 aux niveaux purs,
  0,5 aux niveaux de moyenne (les deux donnent 127 ou 128 là où l'attendu est 127,5). Les tailles impaires ne se comparent pas à une
  boîte (les backends échantillonnent leurs bords) : elles ne servent qu'à une couleur unie. Côté Vulkan seul (`VkTransferChecks`) :
  buffers copiés à l'octet en chaîne (a → b → c → a, et dans le même buffer), un buffer de sommets recopié puis dessiné dans la même
  frame et après le dessin de la frame d'avant (la bonne tranche à chaque fois) ; copies et blits de quatre formats de profondeur (sans
  relecture, la profondeur ne se lit pas : seule la validation parle) ; **0 message de validation** avec la synchronisation, debug puis sans ;
  noms visibles dans le message d'un aléa provoqué (deux copies brutes dans un buffer nommé « r66 named target », dans deux groupes
  de la frame, sans barrière : le message cite le buffer et les groupes). **Contre-épreuves** (barrières retirées à la main puis remises) : sans la barrière
  qui rend un buffer copié lisible par les sommets, `vkCmdDraw` lève `SYNC-HAZARD-READ-AFTER-WRITE` sur « copied vertices » ; sans celle
  qui fait d'un niveau écrit la source du suivant, `SYNC-HAZARD-WRITE-AFTER-WRITE` à chaque transition.
- **Tests purs** (`mvn test`) : `BarrierPlannerTest` (+5 : copie, blit, même sous-ressource en `GENERAL`, chaîne rejouée sur les layouts
  de 2, 3 et 7 niveaux, buffers), `VkCapabilitiesTest` (+1), `TransferRulesTest` (5 : formats qui ne blittent pas ou ne filtrent pas, fenêtre,
  rectangles qui se touchent, envois après copie, chaîne), `MipReferenceTest` (3). Le contrôle « les appels des lots suivants lèvent une
  `RenderException` qui nomme le lot » de R6.2 a disparu avec `notYet`.
- **Pour R6.7** : l'image de la swapchain n'est ni source ni cible d'une copie de l'API (la fenêtre est refusée) ; `endFrame` n'a pas bougé.
- **Limites connues** : les copies ne passent pas par la file de transfert (une seule file) ; les envois (`VkUploads`) gardent leurs
  barrières larges et ne passent pas par `BarrierPlanner` ; une copie de buffer met une barrière mémoire globale, pas une barrière par
  buffer (plus simple, un peu plus large qu'il ne faut) ; une chaîne de mips de tableau pose deux barrières par couche et par niveau
  (corrigé : voir « Après relecture »).
- **Après relecture (2026-12-04).** Sept corrections de la relecture, des commits de gale seul (rien dans les autres modules). Règles dans `RENDER_API.md` (paragraphe « Copies, blits et chaînes de mips »).
  - **Blit et sRGB** (`GlFrame.blit`) : GL forçait `GL_FRAMEBUFFER_SRGB` à faux et recopiait les octets, `vkCmdBlitImage` décode une source
    sRGB et encode une cible sRGB. **Décision : le blit de l'API est correct en couleur, partout** (pas de refus des croisements sRGB/UNORM) :
    `GL_FRAMEBUFFER_SRGB` est allumé le temps du `glBlitNamedFramebuffer` par le cache d'état (`flag`, remis à sa valeur d'avant ; la
    façade rend son état à la fermeture comme d'habitude ; `GlDeviceSmoke` vérifie que le drapeau est éteint avant et après). Mesuré
    sur llvmpipe, **GL et lavapipe donnent les mêmes octets** : avant, GL rendait sRGB vers UNORM « 0 17 34 51… » (les octets) là où
    Vulkan rendait « 0 1 4 8 15… » (décodé), et un damier sRGB 2 pour 1 donnait 127 contre 187. `glGenerateMipmap` d'une texture sRGB
    fait déjà la moyenne en lumière linéaire sous llvmpipe (aucun changement). Scénarios `TransferScenarios.srgbBlits` (sRGB vers UNORM,
    UNORM vers sRGB, sRGB vers sRGB à la même taille, `LINEAR` 2 pour 1 d'un damier ROUGE/BLEU alpha 255/0) et `srgbMips` (32 × 32,
    5 niveaux), lancés par `GlDeviceSmoke` et `VkTransferChecks`, contre un modèle (`MipReference.levelsSrgb`, `decoded`, `encoded` :
    décoder, moyenner, encoder, l'alpha jamais). **Écarts mesurés au modèle (unités de 8 bits), identiques des deux côtés** : décodé 0,70,
    encodé 0,52, aller et retour 0,00, `LINEAR` en lumière linéaire 0,52, chaîne : 0,0 aux niveaux 0 et 1, 0,5 aux suivants. Tolérance :
    0 là où le modèle donne un entier, un octet sinon (le modèle ne s'arrondit pas d'un niveau à l'autre, un backend si). Non mesuré sur un
    GPU réel : c'est la règle de la spécification (§18.3.1).
  - **Fenêtre cible d'un blit** (`FrameRules.checkTransferViews`, `GlFrame.blit`, `VkTransfers.blit`) : permise comme **cible d'un `blit`
    seulement** (ni source, ni cible d'une copie). GL : le framebuffer 0 (`GlTexture.framebuffer()`), rectangle compté depuis le bas ;
    Vulkan : `VkWindow.colorTexture()`, dont part la swapchain, avec les coins en Y échangés (`y = H - y`, `H - y - h`, un blit qui
    s'écrit en miroir), barrières de `BarrierPlanner` (la fenêtre repose en `ATTACHMENT_OPTIMAL`, comme une cible, son `TRANSFER_DST`
    déclaré quand elle a un seul échantillon). **Limite qui compte pour R4 : la fenêtre doit avoir un seul échantillon.** Vulkan ne
    blitte pas dans une image multi-échantillon et GL n'y blitte qu'à la même taille ; avec les 4 échantillons par défaut le blit est
    refusé (`IllegalArgumentException` qui nomme les échantillons) : le « rendre petit puis blitter dans la fenêtre » demande une fenêtre
    sans multi-échantillonnage ou une passe qui dessine un rectangle plein. `TransferScenarios.blitIntoTheWindow` : une texture de texels
    tous différents blittée `NEAREST` à la même taille et doublée, la fenêtre capturée, **égale à l'octet à un modèle sur les deux
    backends** (donc entre eux) ; `VkTransferChecks` contrôle aussi le refus de la fenêtre à 4 échantillons et de la copie
    (`VkRenderDevice.windowSamples`, réglage de test, avant la première fenêtre).
  - **Envois et copies** (`UploadTracker`, `VkFrame.recordUpload`) : le suivi des **buffers est par plage** (comme les rectangles d'une texture :
    deux envois à des octets qui ne se recouvrent pas sont permis ; les copies de buffers déclarent leur plage). Un `upload` qui suit, dans
    la frame, une copie, un blit ou une chaîne sur les mêmes octets ou texels n'est plus refusé : `onUpload` rend vrai et Vulkan
    l'enregistre **dans le tampon des passes à sa place** (staging déjà rempli, une copie entre `beforeUpload`/`afterUpload` de
    `BarrierPlanner`, ou les barrières mémoire des copies de buffers ; le staging à soi est libéré avec les autres) : le glyphe, la chaîne,
    le glyphe suivant, la chaîne marchent. **Aucune passe ouverte** (règle commune, `IllegalStateException`, rien n'est enregistré). Restent
    refusés l'envoi sur une texture déjà échantillonnée ou un buffer déjà dessiné (règle de §2.2, pour une autre raison). Scénarios :
    `TransferScenarios.uploadsBetweenChains` (envoyer la moitié gauche du niveau 0, chaîne, relire le niveau 1, envoyer la moitié droite,
    chaîne, tout relire ; GL et Vulkan, même modèle ; **sans l'enregistrement en ligne le scénario échoue** : « the upload of the right half
    came before the chain ») et `VkTransferChecks.uploadsBetweenCopies` (un buffer `DYNAMIC` copié avant et après un envoi : deux contenus).
  - **`LINEAR` dans une sous-ressource** (`FrameRules.blit`) : refusé quel que soit l'écart des rectangles (le filtre lit au-delà du bord de
    la source) ; `NEAREST` à l'écart reste.
  - **Chaîne de mips** (`VkTransfers.generateMipmaps`) : une région à `layerCount` = couches par niveau, une barrière par niveau
    (`BarrierPlanner.Barrier.layerCount`) au lieu d'un blit et de deux barrières par couche et par niveau.
  - **`slot()`** (`VkRenderDevice`) : le créneau est gardé après le nom de ses deux tampons de commandes ; **`MipReference`** : la
    tolérance est par valeur (`tolerance`, `maxExcess` : 0 là où la moyenne du canal est entière, un octet sinon, même si un autre canal du
    même texel a une fraction).
  - Vérifié : `BarrierPlannerTest`, `VkCapabilitiesTest`, `TransferRulesTest`, `MipReferenceTest`, `UploadTrackerTest`, `UploadRulesTest` et
    les tests du module qui touchent aux règles (66 classes, 0 échec) ; `vk-device-check.sh` (137 PASS, 0 message de validation, synchronisation
    comprise), `gl-device-check.sh` (30 PASS), `render-api-check.sh --backend vulkan` (GL 0 px, Vulkan comme avant), `vk-swapchain-check.sh` ;
    gale installé, ege, dementia, eMapFactory, eMapFactoryZeroK compilent ; `dementia/tools/reference-images.sh compare`
    `REF_MAX_PIXELS=0 REF_FUZZ=0` : 6 scènes, 0 px.

**R6.7, faits (2026-12-04).** Quatre commits de code dans gale, plus celui-ci : le réglage neutre de la synchronisation
verticale (et l'intervalle d'échange de GL), la fenêtre SDL3 et la swapchain, la vérification `vk-swapchain-check` (et la démo à
la main), `vk-fallback-check` avec la vraie fenêtre `sdl`. GL n'a changé que par l'intervalle d'échange (ci-dessous).

- **Synchronisation verticale (V11)** : `GaleApplication.setVsync(boolean)` / `isVsync()` ; avant `Gale.run`, lue à l'ouverture
  (`WindowConfig.vsync`, le constructeur à quatre arguments reste : sans) ; après, `GaleContext.setVsync` → fil GUI →
  `WindowBackend.setVsync` (défaut sans effet). `-Dgale.vsync=true|false` force (`window.VsyncSetting`, pur ; une autre valeur
  est ignorée avec un `WARN`). GL : `AwtSurface.setVsync` → `GlAwtSurface` pose l'intervalle à la création du contexte et au
  `paintGL` qui suit un changement (`GlSwapInterval` : `GLX_EXT_swap_control`, sinon `GLX_SGI_swap_control` pour 1 ;
  `WGL_EXT_swap_control` ; `kCGLCPSwapInterval`). Vulkan : `VulkanSurface.vsync()`, lu à chaque fermeture de frame. La fenêtre
  headless garde le réglage (`isVsync()`), testé de bout en bout dans `HeadlessWindowTest` (la propriété comprise).
  **Écart** : « intervalle 0 comme aujourd'hui » ne tenait que sous Windows et macOS : lwjgl3-awt n'applique `GLData.swapInterval`
  que là, la fenêtre GL de Linux tournait au défaut du pilote. gale pose maintenant 0 lui-même : sur un pilote qui synchronise
  par défaut (NVIDIA « Sync to VBlank », Mesa), les frames GL ne sont plus bridées tant que l'application ne demande pas la
  synchronisation (dementia ne la demande pas encore). Sous Xvfb (llvmpipe, ni `GLX_EXT_swap_control` ni moyen de poser 0) rien
  ne change, une ligne `DEBUG`.
- **Fenêtre SDL3** (`window.sdl`) : `Sdl`, 19 fonctions liées à la main par FFM, la bibliothèque chargée au premier usage
  (`libSDL3.so.0`, `SDL3.dll`, `libSDL3.0.dylib`), `SDL_HINT_NO_SIGNAL_HANDLERS` (la JVM garde SIGINT et SIGTERM). `SdlWindow` :
  `SDL_WINDOW_VULKAN | SDL_WINDOW_RESIZABLE`, boucle de `HeadlessWindow` sur le fil de `Gale.run`, une attente d'événement SDL de
  10 ms au plus quand rien n'est dessiné (les actions postées d'un autre fil attendent autant) ; fermeture et `SDL_EVENT_QUIT` →
  `closeRequested`, `PIXEL_SIZE_CHANGED` → `resized`, déplacée → `moved`, réduite → taille en pixels 0×0 pour le périphérique
  (rien n'est présenté, les frames continuent), rendue, maximisée ou exposée → `WindowListener.exposed()` (nouveau, défaut vide ;
  `WindowContext` → `requestUpdateSize`). Titre, taille, position ; entrées, plein écran, écrans, capture du pointeur : une ligne
  `INFO` « lot S1 » une fois. La taille en pixels et le réglage vsync sont des champs `volatile` mis à jour par les événements :
  le périphérique les lit sans appel SDL. `SdlWindowProvider` : `sdl`, priorité 200, `VULKAN` seulement, `defaultFor(VULKAN)`
  vrai quand la bibliothèque se charge (chargée, jamais initialisée par le choix ; GL et le backend nul ne la demandent jamais).
- **Choix (R6.8 tient)** : la fenêtre par défaut de Vulkan est `sdl` quand SDL3 se charge ; sans SDL3 Vulkan reste sans fenêtre
  par défaut, sauté sans sonde et annoncé. GL reste devant (100 > 50) et n'interroge jamais `sdl`
  (`openGlStaysTheDefaultAndNeverAsksTheSdlWindow`). `BackendsTest` remplace la vraie `sdl` par une factice (son `defaultFor`
  chargerait SDL, V9), installée ou non ; `VkFallbackRun` perd sa fenêtre factice et `vk-fallback-check` gagne A2 (Vulkan préféré,
  rien demandé : `vulkan` + `sdl`). Le « Pour R6bis » de R6.8 est rempli : avec `PRIORITY = 200`, le défaut a sa fenêtre. Limite :
  une machine qui a SDL3 sans affichage choisit `sdl` puis échoue à l'ouverture (`SDL_Init(SDL_INIT_VIDEO) failed: ...`), sans
  repli : le choix ne teste que la bibliothèque (corrigé après relecture, plus bas).
- **Surface et périphérique** : `VkBackendProvider.create` crée la surface (`SDL_Vulkan_CreateSurface`), décrit les GPU avec elle
  (`VulkanInstance.describeDevices(surface)` : `vkGetPhysicalDeviceSurfaceSupportKHR` par famille ; un échec de la requête =
  ne présente pas), choisit avec `surface = true` (`GpuChoice`), `VulkanDevice(…, true)` (`VK_KHR_swapchain`), puis
  `VkRenderDevice.presentTo(window, surface)` qui prend la surface, même s'il échoue. Un échec avant détruit la surface
  (`vkDestroySurfaceKHR`) puis l'instance. `GpuChoice.refuseSurface` et le TODO de `describeDevices` sont partis
  (`GpuChoiceTest` : un GPU qui présente est choisi, un discret qui ne présente pas cède la place à lavapipe qui présente).
- **Swapchain** (`VkSwapchain` ; décisions pures dans `SwapchainRules`, `SwapchainRulesTest`, 11 tests) : `B8G8R8A8_UNORM` +
  `SRGB_NONLINEAR` (le format de la fenêtre, sans conversion sRGB, comme GL ; un seul `UNDEFINED` = libre ; refus nommé sinon),
  mode V11, `minImageCount + 1` borné par `maxImageCount`, étendue = `currentExtent` sinon la taille de la fenêtre du
  périphérique dans les bornes, `compositeAlpha` opaque si offert (sinon `INHERIT`, sinon le premier), `preTransform` courant,
  usage `COLOR_ATTACHMENT` (+ `TRANSFER_DST` si offert : la fenêtre à 1 échantillon y est copiée, `vkCmdCopyImage`, au lieu
  d'être résolue). Faite à la première fermeture ; refaite avant l'acquisition quand elle est périmée (`setWindowSize`,
  `SUBOPTIMAL`, `OUT_OF_DATE`), que la taille de la fenêtre du périphérique a changé ou que `vsync()` a changé. lavapipe +
  `offscreen` : `minImageCount` 4 (5 images), `currentExtent` indéfini, `MAILBOX` et `FIFO` seulement, alpha opaque ou prémultiplié.
- **Fermeture de frame** (`VkRenderDevice.endFrame`) : passe ouverte fermée, captures enregistrées (comme hors écran), puis, si le
  périphérique présente et que la fenêtre a été dessinée : acquisition (`acquired[créneau]`, 1 s au plus), résolution de
  `VkWindow.colorTexture()` dans l'image (rendu dynamique sans dessin, `LOAD`, `AVERAGE`, aire = intersection des tailles), image
  `UNDEFINED` → `ATTACHMENT_OPTIMAL` (étage `COLOR_ATTACHMENT_OUTPUT`, chaîné à l'attente du sémaphore) puis → `PRESENT_SRC_KHR`
  (`VkBarriers.image(long, aspects, …)` : `BarrierPlanner` inchangé, la couleur de la fenêtre garde ses barrières) ; fin du
  command buffer ; soumission qui attend `acquired` à `COLOR_ATTACHMENT_OUTPUT` et signale `rendered[image]` et la timeline
  (`VulkanDevice.submit(…, acquired, rendered)`) ; présentation en dernier, après la comptabilité de la frame. `OUT_OF_DATE` à
  l'acquisition : refaite, seconde acquisition, sinon frame non présentée ; `SUBOPTIMAL` : présentée puis refaite ;
  `TIMEOUT`/`NOT_READY` : non présentée (`WARN`). Taille en pixels 0 : soumise sans acquisition. Une soumission qui échoue après
  l'acquisition fait attendre le sémaphore par une soumission vide (`VulkanDevice.consume`) et périme la swapchain. Le
  retournement Y de la fenêtre reste : ses lignes sont déjà de haut en bas, comme l'image présentée.
- **Écart (§5, réfection)** : `vkQueueWaitIdle` à chaque réfection (pas seulement au redimensionnement), puis l'ancienne
  swapchain (passée en `oldSwapchain`), ses vues et ses sémaphores `rendered` sont détruits aussitôt, sans file de destruction :
  plus simple, et la seule attente sûre des sémaphores de présentation sans `VK_EXT_swapchain_maintenance1` ; une réfection est
  rare (redimensionnement, vsync). La validation de synchronisation n'en dit rien. (Faux pour les sémaphores `rendered` : voir
  « Après relecture », ils survivent désormais quelques frames.)
- **Écart (§5, étape 4 ; décision sur l'alpha)** : la capture ne lit jamais l'image de la swapchain ; elle passe toujours par la
  résolution dans l'image à nous, enregistrée avant l'acquisition, comme hors écran : égale à l'octet à celle du hors écran, sans
  dépendre de `TRANSFER_SRC` de la surface. `captureWindow` garde l'alpha de la fenêtre (191 dans la cellule 4 de l'apicheck) et
  ne met pas 255 quand la swapchain est opaque : la capture dit ce que l'application a écrit, la même chose avec ou sans fenêtre ;
  le compositeur, lui, ignore l'alpha (`compositeAlpha` opaque).
- **Démontage et captures** : `teardown` détruit la swapchain (vues, swapchains, sémaphores) puis la surface (`vkDestroySurfaceKHR`)
  dans son `finally`, avant le périphérique et l'instance. `flushCaptures` ne dépend pas de `hasGlContext` pour SDL : la surface
  est valide tant que la fenêtre existe, `shutdown` passe `true` et les captures sont livrées avant `onDestroy` (la capture de
  `VkSwapchainRun` en dépend) : rien à changer.
- **`tools/vk-swapchain-check.sh`** (`VkSwapchainRun`, `lourd -c`, sans X ni affichage, `SDL_VIDEO_DRIVER=offscreen` +
  `VK_EXT_headless_surface`, lavapipe seul, couches implicites coupées, validation de synchronisation) : 300 frames dans la
  fenêtre `sdl` (fenêtre par défaut, aucun `-Dgale.window`), trois redimensionnements (80×60 → 96×64 → 120×90 → 72×56), une
  réduction (frames 70 à 100 : `SDL_MinimizeWindow` répond « That operation is not supported » au pilote `offscreen`, les
  événements `MINIMIZED`/`RESTORED` que SDL enverrait sont poussés par `SDL_PushEvent`), vsync activé une fois en cours (`MAILBOX`
  → `FIFO`) : 270 présentées, 30 non présentées, refaite 4 fois, **0 message de validation** ; la même application sous
  `-Dgale.window=headless` donne une capture égale à l'octet (16128 o) ; puis sans debug. La surface headless n'a pas de vblank :
  `FIFO` n'y bride rien.
- **Essai à la main sur l'écran (NVIDIA, par l'utilisateur ; jamais lancé ici)** : `VkWindowDemo` (sources de test), une
  couleur qui dérive, un carré qui longe le bas de la fenêtre (l'orientation), vsync basculé toutes les 5 s avec les images par
  seconde de chaque période ; un argument facultatif donne une durée en secondes. Depuis `gale/`, après
  `. ../.island/manifest/java-home.sh`, `lourd -c mvn -o -q test-compile` et une fois `tools/vk-swapchain-check.sh` (qui écrit
  `target/cp-test.txt`) :
  `"$JAVA_HOME/bin/java" -Xmx256m --enable-native-access=ALL-UNNAMED -Dgale.backend=vulkan -Dgale.debug=true -cp "target/test-classes:target/classes:$(cat target/cp-test.txt)" org.atriasoft.gale.render.vk.VkWindowDemo`
  (`-Dgale.window=sdl` est le défaut ; `-Dgale.vsync=true` fige le réglage). Attendu : `Vulkan on NVIDIA ... presenting to the
  window 'sdl', validation layer on`, `Vulkan swapchain WxH, N images, MAILBOX|IMMEDIATE`, avec vsync la fréquence de l'écran,
  sans bien plus et sans déchirure en `MAILBOX` ; redimensionner, réduire, rendre : aucune erreur ni message de validation ; la
  fermeture termine avec 0.
- **Après relecture (2026-12-04)** : dix commits de code dans gale (la swapchain, la fenêtre SDL, la synchronisation verticale GL) puis celui-ci ;
  `vk-swapchain-check.sh`, `vk-fallback-check.sh`, `vk-device-check.sh`, `gl-device-check.sh`, `render-api-check.sh --backend
  vulkan` et les six scènes de dementia (0 px) repassent.
  1. *Écart g, la copie à 1 échantillon* : la barrière `UNDEFINED` → `TRANSFER_DST` avait `COPY` pour étage source alors que la
     soumission attend `acquired` à `COLOR_ATTACHMENT_OUTPUT` : la transition et la copie pouvaient partir avant que la présentation
     rende l'image. Choix : l'étage source de la barrière devient `COLOR_ATTACHMENT_OUTPUT`, l'étage de l'attente (le premier
     champ de synchronisation d'une barrière doit recouper l'étage de l'attente du sémaphore qui la précède, c'est ce qui chaîne
     l'acquisition à la transition) ; l'étage de destination reste `COPY`. Attendre à `COPY | COLOR_ATTACHMENT_OUTPUT` dans
     `VulkanDevice.submit` aurait aussi tenu mais élargi l'attente de tous les chemins, pour un seul. `vk-swapchain-check.sh`
     fait un tour de plus avec `-Dgale.vk.windowSamples=1` (validation de synchronisation, capture égale à l'octet).
  2. *`TRANSFER_DST` absent* : la fenêtre à 1 échantillon sur une surface qui ne l'offre pas lève une `RenderException` nommée
     dans `VkSwapchain.make` (`acquire` reçoit les échantillons de la fenêtre), au lieu d'une erreur de validation ; pas de passe
     de copie plein écran de repli. La fenêtre par défaut a 4 échantillons, résolus dans l'image : elle n'a pas besoin de
     `TRANSFER_DST`, seul le réglage de test `-Dgale.vk.windowSamples=1` y est exposé.
  3. *Soumission acceptée, `raiseIfFatal` lève* : `VulkanDevice` compte les soumissions que la file a acceptées
     (`acceptedSubmissions()`, avant `raiseIfFatal`) ; `endFrame` n'appelle `VkSwapchain.abandon` (donc `consume`, qui attend un
     sémaphore binaire déjà consommé) que si ce compte n'a pas bougé.
  4. *`SUBOPTIMAL` en boucle* : `SUBOPTIMAL` (à l'acquisition ou à la présentation) marque la swapchain, sans la refaire à
     chaque frame ; `SwapchainRules.suboptimalDue` : refaite quand `currentExtent` ou `currentTransform` de la surface ont changé
     depuis sa construction, sinon au plus une fois par 120 frames. `OUT_OF_DATE` refait toujours, et sa présentation n'est plus
     comptée comme faite (`Presented` : `DONE`, `SUBOPTIMAL`, `OUT_OF_DATE`, `FAIL`).
  5. *Sémaphores de présentation* : `vkQueueWaitIdle` n'attend pas l'attente de `vkQueuePresentKHR` sur un sémaphore. L'ancienne
     swapchain et ses sémaphores `rendered` sont désormais retirés (`retired`) et détruits `framesInFlight + 1` frames après la
     réfection (à la fermeture, tout, le périphérique étant inactif) ; les vues, elles, sont détruites aussitôt (la file est
     inactive, aucune soumission ne les utilise). Ce que dit la spécification n'est pas plus précis qu'« après la fin de la
     présentation » : sans `VK_EXT_swapchain_maintenance1`, quelques frames de marge est ce qui reste.
  6. *Machine sans affichage* : `SDL_Init(SDL_INIT_VIDEO)` puis `SDL_QuitSubSystem` une fois, dans la sonde de
     `SdlWindowProvider.unavailable(api)` (nouvelle méthode de `WindowBackendProvider`, défaut `null`), la réponse gardée pour le
     processus ; `defaultFor(VULKAN)` en dépend. `Backends` cite la raison dans l'annonce du backend sauté (« no window shows it
     by default (the window 'sdl' cannot open (...)) ») et dans le refus d'un backend nommé : une machine en SSH retombe sur GL au
     lieu d'échouer à l'ouverture. `BackendsTest` et `SdlWindowProviderTest` (décision pure `Sdl.reason`) ; `vk-fallback-check.sh`
     gagne A3 (pilote `x11` sans `DISPLAY`) et force le pilote `offscreen` ailleurs : la sonde ne touche jamais l'affichage de la
     machine.
  7. *Fil de SDL sur macOS* : la vidéo de SDL doit tourner sur le fil principal du processus, ce que la JVM ne donne à `main`
     qu'avec `-XstartOnFirstThread`. `Sdl.mainThreadProblem` (`pthread_main_np`, macOS seulement ; appel direct à la libc de préférence à
     `SDL_IsMainThread`, que je n'ai pas pu vérifier ici) : `SdlWindow.open` lève une `RenderException` qui nomme l'option, la sonde du choix la
     donne pour raison. Écrit dans `RUNTIME.md` ; non vérifiable ici (Linux) : décision pure testée.
  8. *`GlSwapInterval` (écart a)* : ordre `GLX_EXT_swap_control`, `GLX_MESA_swap_control` (`glXSwapIntervalMESA` par son adresse,
     LWJGL 3.3.3 n'a pas de classe ; l'extension est lue dans `glXQueryExtensionsString` de l'écran du contexte), `GLX_SGI_swap_control`
     (intervalle 1 seulement) ; avec SGI seul et un intervalle 0, une ligne `INFO` une fois (« only GLX_SGI_swap_control is
     available, which cannot set an interval of 0 »), les autres échecs pour 0 restent en `DEBUG` (Xvfb). `GlSwapIntervalTest`
     (décision pure). **dementia met maintenant la synchronisation verticale en marche par défaut** (dementia ac87b768) : le 0 ne
     se demande plus que dans ses options.
  Nits : `VulkanSurface.presentationSupported` et `Sdl.vulkanPresentationSupport` (jamais appelés : le choix du GPU interroge
  `vkGetPhysicalDeviceSurfaceSupportKHR`) supprimés ; `SDL_Quit` quand la dernière fenêtre se ferme (compte des fenêtres ouvertes
  dans `Sdl`) ; `SdlWindow.open` détruit la fenêtre, quitte la vidéo et SDL si une exception suit `SDL_CreateWindow`.
- **Avec R6.6** (fait en parallèle, rebasé dessous) : rien de la swapchain ne touche les copies de l'API ; la copie de la fenêtre
  à 1 échantillon dans l'image de la swapchain garde `beforeCopyOut`/`afterCopyOut` de `BarrierPlanner` pour la couleur de la
  fenêtre et `VkBarriers.image(long, aspects, …)` pour l'image de la swapchain, qui n'est pas une texture du périphérique.
- **Pour R6.9** : `RUNTIME.md` (fenêtre `sdl`, `-Dgale.vsync`, la vérification), `API.md` (`setVsync`) et `CLAUDE.md` sont à jour.
- **Pour S1** : les entrées se branchent dans `SdlWindow.handle` (types `0x300` à `0x12FF`, aujourd'hui une ligne `INFO`), sur le
  fil de la boucle, traduites en `WindowListener` comme `AwtWindow` ; plein écran, écrans et capture du pointeur aussi. L'attente
  de 10 ms quand rien n'est dessiné pourra devenir un `SDL_WaitEventTimeout` réveillé par `SDL_PushEvent` d'un événement
  utilisateur quand une action est postée. Pour un contexte GL dans SDL (`gale-gl`), `GlSwapInterval` cède la place à
  `SDL_GL_SetSwapInterval`.
  Vérifié : tests purs ciblés (`SwapchainRulesTest`, `VsyncSettingTest`, `SdlWindowProviderTest`, `BackendsTest`, `GpuChoiceTest`,
  `HeadlessWindowTest`, `HeadlessFacadeTest`, `BackendSeamRatchetTest`, `VkBindingsFreshTest`) ; `vk-swapchain-check.sh`,
  `vk-device-check.sh`, `vk-fallback-check.sh` (A à E et A2), `gl-device-check.sh`, `render-api-check.sh --backend vulkan` (GL
  0 px, Vulkan au pixel, 0 message) ; gale installé, ege, dementia, eMapFactory, eMapFactoryZeroK compilent ;
  `dementia/tools/reference-images.sh compare` `REF_MAX_PIXELS=0 REF_FUZZ=0` : 6 scènes, 0 px.

**R6.8, faits (2026-12-04).** Trois commits dans gale (le mécanisme et ses tests purs, puis le script) ; GL n'a pas changé.

- **`RenderBackendProvider.unavailable()`** (défaut `null`) : la raison qui rend le backend inutilisable, sondée par `Backends`
  avant l'ouverture de la fenêtre. Un fournisseur ne lève pas ; si le sien lève (`RuntimeException`, `LinkageError`), `Backends`
  en fait la raison (« the probe of the backend failed: ... »), une raison vide devient « no reason given ». Seul `VkBackendProvider`
  la redéfinit (GL et le nul rendent `null` : GL n'a pas de contexte avant sa fenêtre, voir plus bas).
- **Sonde de Vulkan** : `VulkanInstance.create("gale", [], debug = false)` (aucune extension de surface, aucune couche, même sous
  `-Dgale.debug`), `GpuChoice.choose(describeDevices(), -Dgale.vk.device, surface = false)`, instance détruite aussitôt ; la
  `RenderException` du choix donne la raison, avec la liste des GPU et de leurs exigences manquées. Pas de cache : le choix
  n'appelle la sonde qu'une fois par démarrage, `create` refait une instance (§2). Une sonde coûte la création d'une instance.
  La présentation (extension de surface, famille qui présente) reste vérifiée par `create`, dont
  l'échec arrête l'application (`stop(1)`) : le repli ne couvre que ce que la sonde voit sans surface.
- **Choix** (`Backends.select`, 5ᵉ argument : le consommateur de l'annonce, le journal par défaut) : **sans** `-Dgale.backend`, les
  backends qui dessinent sont parcourus par priorité décroissante, le premier sans raison l'emporte, les suivants ne sont pas
  sondés ; ceux de priorité plus haute écartés sont annoncés dans **une seule ligne** `WARN` de `Backends` (« the render backend
  'vulkan' cannot run (RAISON sur une ligne); the render backend 'gl' (OPENGL) is used instead (ask for one with
  -Dgale.backend=NAME ...) »). Aucun backend utilisable : « No render backend can run: » suivi de chaque raison. **Avec**
  `-Dgale.backend=NAME` : seul celui-là est sondé ; une raison donne une `IllegalArgumentException` « The render backend 'vulkan'
  (-Dgale.backend) cannot run, and no other is taken in its place: RAISON », que `Gale.run` rend en `GaleStartException`
  (« Can not allocate the interface of the GUI: ... », exit 1 par l'exception non rattrapée).
- **Écarts au plan** : aucun `-Dgale.backend=auto` (le §2 n'en définit pas : sans propriété, c'est déjà le choix par priorité).
  Le repli choisit le backend **puis** la fenêtre : une fenêtre nommée qui ne montre pas l'API du repli (`-Dgale.window=headless`
  devant un Vulkan indisponible, repli GL) est refusée comme d'habitude, sans que le repli plie la fenêtre. Le défaut reste
  GL (priorité 100 > 50) : la sonde de Vulkan n'est donc jamais appelée sans `-Dgale.backend=vulkan` aujourd'hui, ce qui garde
  `mvn test` et les applications GL sans chargeur Vulkan (V9).
- **Tests** (`BackendsTest`, fournisseurs factices, sans `libvulkan`) : priorités échangées (Vulkan 200 > GL 100) disponible : choisi,
  GL non sondé ; indisponible : GL, une annonce d'une ligne (raison sur plusieurs lignes aplatie, noms et `-Dgale.backend=NAME`) ;
  demandé et indisponible : refus avec la raison, aucun repli, aucune annonce, aucun autre sondé ; demandé et disponible ; tous
  indisponibles ; sonde qui lève ou muette ; la fenêtre du repli ; l'annonce dans le journal sans consommateur. Les tests de
  `BackendsTest` qui choisissaient le vrai `vulkan` par son nom prennent un factice du même nom : sa sonde chargerait `libvulkan`.
- **`tools/vk-fallback-check.sh`** (`VkFallbackRun`, `lourd -c`, sans X, lavapipe ou un fichier de pilote absent, jamais le
  pilote NVIDIA) : A. lavapipe, Vulkan préféré (200 autour du vrai fournisseur), rien demandé : `vulkan`, aucune annonce ;
  B. `VK_DRIVER_FILES` vers un fichier absent, `-Dgale.backend=vulkan -Dgale.window=headless` par `Gale.run` : `GaleStartException`
  « ... cannot run, and no other is taken in its place: vulkan: no Vulkan 1.3 driver (vkCreateInstance:
  VK_ERROR_INCOMPATIBLE_DRIVER) », exit 1 ; C. le même sans rien demander : `gl` + `awt`, la ligne d'annonce une fois, exit 0 ;
  D et E : lavapipe avec `-Dgale.vk.device=nvidia` (« no Vulkan device matches gale.vk.device=nvidia » et la liste des GPU) :
  refus puis repli. Le repli ne va que jusqu'au choix : GL ne peut pas ouvrir de fenêtre sans affichage (la fenêtre `headless`
  ne le montre pas), donc rien n'est ouvert.
- **Pour R6bis (fait le 2026-12-13)** : passer `VkBackendProvider.PRIORITY` à 200 suffit au mécanisme ; il faut alors que le défaut ait une fenêtre
  (SDL3, R6.7, `defaultFor`), faute de quoi le choix par défaut saute Vulkan sans le sonder et se replie sur GL, en l'annonçant
  (avant la relecture : refus « No window shows the render API VULKAN ... by default ») ; les éditeurs qui doivent rester en GL
  posent `gale.backend=gl` avant `Gale.run` (§2).
  **Attention aux tests** : dès que Vulkan passe devant GL, le choix par défaut appelle la vraie sonde, et un `mvn test` ou un
  test d'application qui choisit sans nom chargerait `libvulkan` et le pilote de la machine (le NVIDIA ici). Les tests de
  `BackendsTest` prennent des fournisseurs factices (le vrai `vulkan` n'y est que listé, jamais sondé) ; tout autre test qui passe
  par `Backends.select()` ou `Gale.run` sans `-Dgale.backend` devra poser `gale.backend=gl` ou `null`, ou une sonde factice.
- **Après relecture** : (1) `BackendsTest` ne sonde plus jamais le vrai `vulkan` (un factice de même nom, priorité et API ; un seul test
  vérifie que `ServiceLoader` liste les trois avec leurs priorités, sans appeler `unavailable()`). (2) `Backends` vérifie la fenêtre
  **avant** la sonde : le choix par défaut saute sans sonder un candidat dont l'API n'est pas montrée par la fenêtre demandée
  (`-Dgale.window`, sinon la fenêtre par défaut ; Vulkan sans fenêtre par défaut est donc sauté et annoncé, plus refusé) ; un backend
  nommé avec une fenêtre qui ne le montre pas est refusé sans sonde, au même message. Une fenêtre inconnue est refusée avant toute
  sonde. Quand rien ne peut tourner (`-Dgale.window=headless` et Vulkan indisponible, GL sauté), le message liste chaque raison, la
  sonde de Vulkan comprise. Tests à sondes comptées ; `VkFallbackRun` ajoute une fenêtre factice qui prend Vulkan par défaut pour que
  les cas C et E exercent encore la vraie sonde. (3) Deux instances sur un vrai démarrage Vulkan (sonde, puis `create`) : documenté,
  gardé. (4) `vk-fallback-check.sh` refuse un `GALE_VK_ICD` qui n'est pas lavapipe (`lvp_icd*.json`) sans `GALE_VK_ALLOW_GPU=1`.
  (5) Le test de l'annonce capte la ligne `WARN` du journal ; les `@throws` de `select` sont à jour.

## 10. Risques

1. **Synchronisation fausse et invisible** : lavapipe exécute en série, une barrière manquante y passe souvent. Contre :
   validation de synchronisation dans chaque vérification, invariant du layout de repos, essais à la main sur NVIDIA (R6.7).
2. **lavapipe n'est pas un GPU** : formats (D24), limites, MSAA à 4 seulement. Les vérifications automatiques n'en voient pas
   d'autre (V6) ; un AMD (sans D24) n'est pas sur ce poste.
3. **Coût des appels FFM** : poignées non constantes, transitions de fil. Mesuré en R6.5 ; replis en §1.4.
4. **À-coups de création des pipelines** au premier dessin d'une combinaison : cache disque ; une préparation explicite
   (`device.prepare(pipeline, disposition de passe)`) plus tard si cela se voit.
5. **Biais de profondeur** : l'unité du *depth bias* dépend du format (D24 contre D32F substitué) ; acné ou décollement des
   ombres sur un GPU sans D24.
6. **Accès natif** : `--enable-native-access` (ou le manifeste) partout : scripts, IDE, lanceur Steam.
7. **Aucun shader hérité sous Vulkan** : R6bis dépend du portage complet de R4 (89 shaders hérités,
   `SHADER_LINT.md`).
8. **Conversions Y** (viewport, scissor, effacements, relecture) : une erreur d'un pixel est vite faite ; classe pure, testée,
   et la grille d'`apicheck` (scissor et effacement de rectangle en cellule 4).
9. **Dérive des en-têtes** : `vulkan-headers` monte avec le système ; les liaisons portent leur version et ne changent qu'à la
   régénération, voulue.
10. **SDL3 sur le fil de rendu** : ce qui suppose l'EDT (presse-papiers, dialogues d'ewol) se verra en S1, pas en R6.

## 11. Questions

> **Tranché le 2026-12-04** : V1-V3 et V5-V10 suivent la recommandation ; V4 et V11 sont précisés dans le tableau. Les
> paquets de §12 sont installés ; lavapipe (Mesa 26.3.1, Vulkan 1.4.363) a montré ce que §12 supposait : `VK_EXT_headless_surface`,
> `VK_KHR_depth_stencil_resolve`, *timeline*, rendu dynamique, *synchronization2*, `fillModeNonSolid`, `X8_D24_UNORM_PACK32`,
> `maxVertexOutputComponents` = 128, la couche `VK_LAYER_KHRONOS_validation`.

| # | Question | Recommandation |
|---|---|---|
| V1 | Liaisons : générateur maison sur `vk.xml`, jextract, ou écrites à la main ? | **Générateur maison** (§1.2) : ≈ 6-8 k lignes au style du dépôt contre ≈ 35-50 k ; dispositions contre-vérifiées par gcc (0 écart à la sonde) ; `sType` posé tout seul ; aucun outil hors paquets Arch. Il lit `vk.xml` par le DOM du JDK, écart accepté à « XML par jackson ». |
| V2 | Code généré commis, ou produit à chaque build ? | **Commis**, régénéré à la main par `tools/vk-bindings.sh`, gardé frais par `VkBindingsFreshTest` : gale se construit sans `vulkan-headers`. |
| V3 | Sémaphore timeline pour les frames ? | **Oui** : une timeline (valeur = numéro de frame) remplace les *fences* ; binaires seulement pour la swapchain (la présentation l'exige). Cœur depuis 1.2 ; lavapipe, NVIDIA, RADV, MoltenVK l'ont. |
| V4 | Où mettre le cache de pipelines ? | **Retenu, précisé** : le dossier de cache de la plateforme (Linux `$XDG_CACHE_HOME/atriasoft/gale/vulkan/`, Windows `%LOCALAPPDATA%`, macOS `~/Library/Caches`), fixable au démarrage par l'application (Steam), `-Dgale.vk.pipelineCache=off|CHEMIN` ; `off` dans les vérifications (§6). |
| V5 | SDL3 : dans R6, ou tout en S1 ? | **Fenêtre minimale dans R6** (surface, boucle, taille, fermeture : la swapchain se vérifie), **entrées et bascule du jeu en S1**, en parallèle de R4 (§7). |
| V6 | Le GPU NVIDIA dans les vérifications ? | **Jamais** : `VK_DRIVER_FILES` vers lavapipe (le pilote NVIDIA n'est pas chargé) et refus d'un GPU qui n'est pas un CPU sauf `GALE_VK_ALLOW_GPU=1` ; essais sur NVIDIA à la main, par l'utilisateur. |
| V7 | Propriété de débogage ? | **`-Dgale.debug=true`**, neutre (GL et Vulkan, déjà annoncée par §2.10 de `RENDER_API.md`) ; `gale.glDebug` gardé comme alias. |
| V8 | `DEPTH24` absent (AMD) ? | **Substitué par D32F**, annoncé une fois, `DEPTH24` toujours dans les capacités : les appelants ne branchent pas ; risque 5 accepté. |
| V9 | Vulkan dans `mvn test` ? | **Non** : scripts seulement, comme GL ; ce qui est pur (allocateur, choix du GPU, Y, barrières, clés) est testé dans `mvn test`. |
| V10 | Quand R6 est-il fini ? | **Partagé** : R6 = backend vérifié par `vk-device-check`, `apicheck` et la swapchain (R6.0-R6.9) ; images et partie (R6.10) après R4 et S1, porte de R6bis. |
| V11 | Synchronisation verticale par défaut ? | **Décidé autrement** : un réglage logiciel de l'application, changeable en cours de route, neutre GL / Vulkan ; avec pour le jeu par défaut, sans pour le reste (éditeurs, vérifications) ; `-Dgale.vsync` le force (§5). |

## 12. À installer

| Paquet (Arch, `extra`) | Pourquoi | Quand |
|---|---|---|
| `vulkan-swrast` (lavapipe, Mesa 26.3) | Vulkan sur le CPU : toutes les vérifications, sans GPU ni X | R6.1 |
| `vulkan-validation-layers` | `VK_LAYER_KHRONOS_validation` : `-Dgale.debug`, 0 message exigé dans les vérifications | R6.1 |
| `vulkan-headers` | `vk.xml` et les en-têtes : génération des liaisons et contre-vérification par `cc` (`cc` est installé, pas les en-têtes) ; pas à l'exécution | R6.1, à chaque régénération |
| `vulkan-tools` (facultatif) | `vulkaninfo` (diagnostic), `vkcube` (essai de l'écran) | quand utile |

`sudo pacman -S vulkan-swrast vulkan-validation-layers vulkan-headers vulkan-tools`. Rien d'autre : SDL3 3.4.20, `glslc`,
`spirv-cross` et le chargeur 1.4.363 sont là. **jextract n'est pas nécessaire** si V1 suit la recommandation. Sinon, sans paquet
Arch : le binaire de jdk.java.net/jextract, ou la construction depuis `github.com/openjdk/jextract` (`master`, JDK 23+) avec
`sh ./gradlew -Pjdk_home=… -Pllvm_home=… verify`. Le clang du système ne s'y prête pas tel quel : `/usr/lib/clang/` contient
autre chose que `23`, et le script attend `libclang.so.23` là où Arch installe `libclang.so.23.1`. Il faut un dossier de liens
(`lib/clang/23` → `/usr/lib/clang/23`, `lib/libclang.so.23` → `/usr/lib/libclang.so.23.1`, `include` → `/usr/include`).

Juste après l'installation, R6.1 affiche pour lavapipe (`VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json`) ce que la
conception suppose sans l'avoir vu : version ≥ 1.3, `VK_EXT_headless_surface`, les fonctionnalités optionnelles de §3.2,
`X8_D24_UNORM_PACK32`, `maxVertexOutputComponents` ≥ 64 (`lampPalette` n'en demande plus que 48). Un « non » change la conception à cet endroit.
