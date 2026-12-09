# Lot R5 : gale découpé en modules Maven

Date : 2026-12-09. Conception du lot R5 de `RENDER_BACKENDS.md` (§3), après la fin de R4 : plus aucun module hors de gale ne
touche OpenGL (`FacadeBanTest` partout), `org.lwjgl` n'apparaît que dans `render.gl` (`RenderApiLwjglRatchetTest`), mais LWJGL
reste en portée `compile` dans le `pom.xml` de gale, donc transitif vers tous les modules. R5 coupe cette fuite : **les natifs
LWJGL ne sont tirés que par le backend qui s'en sert**. Les décisions D4 et D6 (§4) tiennent : modules quand l'API est figée,
`gale-vk` en FFM, `gale-gl` en LWJGL tant qu'il sert. Les choix ci-dessous sont pris pour garder chaque application en marche avec
le moins de changements ; ils restent ouverts.

## 0. En bref

- **Un dépôt, un pom parent, quatre modules.** `gale/pom.xml` devient l'agrégateur `gale-parent` ; chaque module est un dossier
  du nom de son artefact : `gale/gale` (artefact `gale`, la base), `gale/gale-gl`, `gale/gale-vk`, `gale/gale-null`. Version
  0.1.0 partout. `doc/` et `tools/` restent à la racine du dépôt. **Aucun paquet ne change de nom** : pas un import ne bouge chez
  les appelants.
- **La base garde son nom d'artefact**, `gale` : les bibliothèques n'ont rien à changer pour compiler.
- **LWJGL ne vit que dans `gale-gl`** ; `gale`, `gale-vk` et `gale-null` n'ont aucune dépendance LWJGL, même en test.
- **Les bibliothèques dépendent de `gale` seul** à la compilation ; **les applications** prennent `gale-gl`, `gale-vk` et
  `gale-null` en portée `runtime`.

## 1. Les modules

| Module | Paquets | Dépendances |
|---|---|---|
| `gale` | `gale`, `context`, `key`, `render` (l'API, `FrameCapture`, `UploadTracker`…), `render.shader` (outils de shaders), `resource`, `tools`, `window` (+ `awt`, `headless`, `pick`, `sdl`) | etk, batik / imageio, jackson, dbus-java |
| `gale-gl` | `render.gl` (dont `GlAwtSurface`, `GlContextLoader`, `GlUploads`, `LegacyReflection`) | `gale`, `lwjgl`, `lwjgl-opengl`, `lwjgl-jawt`, natifs, `lwjgl3-awt` |
| `gale-vk` | `render.vk`, `render.vk.ffi` | `gale` (FFM, aucun natif livré : `libvulkan` vient du pilote) |
| `gale-null` | `render.nil` | `gale` |

- **La fenêtre AWT reste dans `gale`** : `window.awt` est du JDK pur (Swing, entrées, curseurs, glisser-déposer, pipette) et
  demande son canevas au backend par le service `AwtSurfaceFactory`. Le canevas GL (`GlAwtSurface`, `lwjgl3-awt`, `lwjgl-jawt`)
  part avec `gale-gl`. **Pas de module `gale-awt`** : le seul canevas AWT est GL (pas d'`AWTVKCanvas`, `RENDER_VULKAN.md`), il
  viendrait toujours avec `gale-gl`. Le prix : le jeu en SDL + GL tire `lwjgl3-awt` (un petit jar, sans natif à lui) sans s'en
  servir ; un module à part le jour où ce poids compte.
- **GL dans la fenêtre SDL** : `window.sdl` (FFM) et `window.GlContextSurface` restent dans `gale` ; `GlContextLoader`,
  `GlSwapInterval` sont dans `gale-gl`. La couture de S1.4 (`SDL_S1.md` §2.9) devient une frontière de modules.
- **`GlUploads`** reste dans `gale-gl`. La base ne le nommait que dans `resource.DeviceObjects` : une interface de l'API,
  `render.ImmediateUploads`, que `GlDevice` implémente, prend sa place (même comportement : envois immédiats sous GL, `upload`
  du périphérique ailleurs).
- **`FrameCapture`** est déjà dans `render` (base), sans GL. **Les outils de shaders** (`ShaderBuild`, `ShaderCheck`,
  `ShaderLint`, `ShaderTools`) restent dans la base : chaque module à shaders natifs lance `ShaderBuild` avec son propre classpath
  de compilation, qui contient `gale` ; ils n'appellent `glslc` et `spirv-cross` que par processus. **`LegacyReflection`** n'a
  qu'un appelant, `GlProgram` : `gale-gl`.
- **ege ne nomme plus `GlDevice`** (`DepthThumbnailDrawer`, la seule référence à un backend dans le code principal d'un autre
  module) : il lit `DeviceCapabilities.linearFilterFormats()`, que le périphérique GL remplit désormais de tous les formats
  (une texture de profondeur s'échantillonne linéairement en GL ; `supportsBlit` et `supportsMipmaps` excluaient déjà la
  profondeur). Même image, sans `instanceof`.

## 2. Découverte des backends

`ServiceLoader`, comme aujourd'hui ; chaque module déclare ses fournisseurs dans son propre `META-INF/services` : la base les trois
fenêtres, `gale-gl` `GlBackendProvider` et `GlAwtSurfaceFactory`, `gale-vk` `VkBackendProvider`, `gale-null` `NullBackendProvider`.
Les règles de `Backends` ne changent pas : priorités, `RenderBackendProvider.unavailable()` avant la fenêtre, un nom demandé jamais
remplacé, le repli du choix par défaut annoncé une fois. **Un seul ajout** : un nom connu dont le module manque (`gl` →
`org.atriasoft:gale-gl`, `vulkan` → `gale-vk`, `null` → `gale-null`) est refusé par un message qui nomme le module à ajouter en
portée `runtime`, et l'absence de tout backend dit lesquels existent.

## 3. Qui dépend de quoi

| Module | `gale` | `gale-gl` | `gale-vk` | `gale-null` |
|---|---|---|---|---|
| ewol | compile | test | test | test |
| ege | (par ewol) | test | test | test |
| loader3d, eMapRender | compile | — | — | test |
| ewolmaterialdesign, ephysics-skeleton | (rien, ou par loader3d) | — | — | — |
| dementia, eMapFactory, eMapFactoryZeroK, labs d'eFlora, d'eArchi, d'eFauna | (par ege) | runtime | runtime | runtime |
| `ewol/samples`, `ege/samples` | (par ewol, ege) | runtime | runtime | runtime |

- `test` dans ewol et ege : leurs outils (`ui-reference.sh`, `ui-reference-vulkan.sh`, `showcase.sh`, `scene-check.sh`) lancent
  GL et Vulkan depuis le classpath de test ; `gale-null` pour les tests qui font un `NullDevice`.
- `runtime` dans les applications : `dependency:build-classpath`, que tous les scripts appellent, les donne sans rien changer
  aux scripts. Le classpath de test d'une application contient aussi les backends (Maven y met la portée `runtime`).
- Le classpath de **compilation** d'une bibliothèque n'a donc aucun LWJGL : `mvn dependency:tree -Dscope=compile` le montre (§6).

## 4. Les tests de gale

Chaque test va dans le module qui le compile : la base garde les tests purs ; `gale-null` reçoit `render.nil` et les tests de la
base qui ont besoin d'un périphérique (contexte, ressources, fenêtre headless, règles de frame : ils font un `NullDevice`) ;
`gale-vk` `render.vk` ; `gale-gl` `render.gl` et ce qui veut les trois fournisseurs ensemble (`BackendsTest`, `GaleRunTest`, la
vérification `test/apicheck`). Les fixtures partagées (`TransferScenarios`, `InterruptScenarios`, `MipReference`, `TestLayouts`,
les shaders d'essai) restent dans la base et passent par son `test-jar` ; `gale-vk` publie le sien pour `VkValidationWatch`. Ordre
du réacteur : `gale`, `gale-null`, `gale-vk`, `gale-gl`.

Les cliquets deviennent des **frontières de modules** : la base, `gale-vk` et `gale-null` vérifient qu'aucune classe LWJGL n'est sur
leur classpath de test (`Class.forName` échoue) ni aucun backend qu'ils ne déclarent pas ; `gale-gl` vérifie qu'il porte LWJGL ;
le balayage des sources (« `org.lwjgl` hors de `render.gl` », le ban de la façade) couvre les quatre modules depuis la base.

## 5. Ordre des commits

Chaque poussée garde `develop` constructible :

1. gale : `ImmediateUploads` ; les formats filtrés linéairement du périphérique GL. ege : `DepthThumbnailDrawer` sans `GlDevice`.
2. gale : le parent et les quatre modules ; tout le code dans `gale` (l'ancien artefact, complet : la cale), `gale-gl`, `gale-vk`,
   `gale-null` vides.
3. Les consommateurs déclarent `gale-gl`, `gale-vk`, `gale-null` (vides, donc sans effet).
4. gale : `render.gl` part dans `gale-gl` avec LWJGL, puis `render.vk` dans `gale-vk`, puis `render.nil` dans `gale-null` (la cale
   se vide).
5. gale : le message du module manquant, les frontières, les outils, la doc.

**Outils de gale** : ils prennent le classpath de test de `gale-gl` (tous les modules, test-jars compris) ou, pour les vérifications
Vulkan, celui de `gale-vk` (la preuve que Vulkan tourne sans LWJGL), écrit par un seul appel Maven dans le réacteur
(`test-compile dependency:build-classpath`, `tools/classpath.sh`). Les scripts des autres modules passent par leur propre
`dependency:build-classpath` : seuls ceux qui nomment le dossier ou le jar de gale changent (labs).

**Shaders natifs** : rien ne change. L'exécution `shader-build` reste dans le pom de la base (sans outil : gale n'a pas de shader
natif principal) ; ege, ewol, eMapRender et dementia gardent la leur, `ShaderBuild` étant dans `gale`. La règle Q-R4-25 tient :
ege, eMapRender et les exemples d'ege exigent `glslc` et `spirv-cross`, seul dementia peut s'en passer.

**Manifeste** : la liste des dépôts ne change pas (gale reste un dépôt). Le `pom.xml` racine garde `<module>gale</module>`,
l'agrégateur apporte ses quatre modules et le réacteur les ordonne ; `init-maven-repo.sh` ne change pas. `CLAUDE.md` et les
commentaires du pom racine décrivent les modules.

## 6. Faits

(À remplir à la fin du lot.)
