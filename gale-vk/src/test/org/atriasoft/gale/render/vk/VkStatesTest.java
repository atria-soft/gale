package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.ColorMask;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.shader.ProgramLinker;
import org.atriasoft.gale.render.shader.ReflectionJson;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The translation tables of a pipeline state to Vulkan, the keys of the set layouts, the SPIR-V check (RENDER_VULKAN.md section 6). */
class VkStatesTest {
	private static final String SAMPLE_FIXTURES = "/org/atriasoft/gale/render/shader/sample/";
	private static final String CHECK_FIXTURES = "/org/atriasoft/gale/render/shader/apicheck/";

	@Test
	void everyValueOfTheApiHasATranslation() {
		final Set<Integer> formats = new HashSet<>();
		for (final VertexFormat format : VertexFormat.values()) {
			formats.add(VkStates.vertexFormat(format));
		}
		assertEquals(VertexFormat.values().length, formats.size(), "one VkFormat per vertex format");
		final Set<Integer> topologies = new HashSet<>();
		for (final Topology topology : Topology.values()) {
			topologies.add(VkStates.topology(topology));
		}
		assertEquals(Topology.values().length, topologies.size());
		final Set<Integer> factors = new HashSet<>();
		for (final BlendFactor factor : BlendFactor.values()) {
			factors.add(VkStates.blendFactor(factor));
		}
		assertEquals(BlendFactor.values().length, factors.size());
		final Set<Integer> ops = new HashSet<>();
		for (final BlendOp op : BlendOp.values()) {
			ops.add(VkStates.blendOp(op));
		}
		assertEquals(BlendOp.values().length, ops.size());
		for (final PolygonMode mode : PolygonMode.values()) {
			VkStates.polygonMode(mode);
		}
		for (final CullMode cull : CullMode.values()) {
			VkStates.cullMode(cull);
		}
	}

	@Test
	void theTranslationsAreTheOnesOfVulkan() {
		assertEquals(Vk.VK_FORMAT_R32G32B32_SFLOAT, VkStates.vertexFormat(VertexFormat.FLOAT3));
		assertEquals(Vk.VK_FORMAT_R8G8B8A8_UNORM, VkStates.vertexFormat(VertexFormat.UNORM8X4), "UNORM8X4 is read as a normalised vec4");
		assertEquals(Vk.VK_FORMAT_R32G32_SINT, VkStates.vertexFormat(VertexFormat.INT2), "an integer attribute stays an integer");
		assertEquals(Vk.VK_FORMAT_R32_UINT, VkStates.vertexFormat(VertexFormat.UINT));
		assertEquals(Vk.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN, VkStates.topology(Topology.TRIANGLE_FAN));
		assertEquals(Vk.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP, VkStates.topology(Topology.LINE_STRIP));
		assertEquals(Vk.VK_POLYGON_MODE_LINE, VkStates.polygonMode(PolygonMode.LINE));
		assertEquals(Vk.VK_CULL_MODE_FRONT_BIT, VkStates.cullMode(CullMode.FRONT));
		assertEquals(Vk.VK_CULL_MODE_NONE, VkStates.cullMode(CullMode.NONE));
		assertEquals(Vk.VK_FRONT_FACE_CLOCKWISE, VkStates.frontFace(FrontFace.CW));
		assertEquals(Vk.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA, VkStates.blendFactor(BlendFactor.ONE_MINUS_CONSTANT_ALPHA));
		assertEquals(Vk.VK_BLEND_OP_REVERSE_SUBTRACT, VkStates.blendOp(BlendOp.REVERSE_SUBTRACT));
		assertEquals(Vk.VK_COLOR_COMPONENT_R_BIT | Vk.VK_COLOR_COMPONENT_G_BIT | Vk.VK_COLOR_COMPONENT_B_BIT | Vk.VK_COLOR_COMPONENT_A_BIT,
				VkStates.colorMask(ColorMask.ALL));
		assertEquals(0, VkStates.colorMask(ColorMask.NONE));
		assertEquals(Vk.VK_COLOR_COMPONENT_R_BIT | Vk.VK_COLOR_COMPONENT_A_BIT, VkStates.colorMask(new ColorMask(true, false, false, true)));
		assertEquals(Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, VkStates.descriptorType(BindingKind.RING_BLOCK));
		assertEquals(Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, VkStates.descriptorType(BindingKind.BUFFER_BLOCK));
		assertEquals(Vk.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VkStates.descriptorType(BindingKind.TEXTURE));
	}

	@Test
	void theDynamicStatesAreTheOnesOfTheDesign() {
		final int[] thin = VkStates.dynamicStates(false);
		assertArrayEquals(new int[] { Vk.VK_DYNAMIC_STATE_VIEWPORT, Vk.VK_DYNAMIC_STATE_SCISSOR, Vk.VK_DYNAMIC_STATE_BLEND_CONSTANTS, Vk.VK_DYNAMIC_STATE_DEPTH_BIAS,
				Vk.VK_DYNAMIC_STATE_DEPTH_BIAS_ENABLE, Vk.VK_DYNAMIC_STATE_CULL_MODE, Vk.VK_DYNAMIC_STATE_FRONT_FACE, Vk.VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE,
				Vk.VK_DYNAMIC_STATE_DEPTH_WRITE_ENABLE, Vk.VK_DYNAMIC_STATE_DEPTH_COMPARE_OP }, thin);
		final int[] wide = VkStates.dynamicStates(true);
		assertEquals(thin.length + 1, wide.length);
		assertEquals(Vk.VK_DYNAMIC_STATE_LINE_WIDTH, wide[thin.length], "the line width is dynamic with wide lines only");
		thin[0] = -1;
		assertEquals(Vk.VK_DYNAMIC_STATE_VIEWPORT, VkStates.dynamicStates(false)[0], "a copy each time");
	}

	private static String fixture(final String folder, final String name) {
		try (InputStream stream = VkStatesTest.class.getResourceAsStream(folder + name)) {
			assertNotNull(stream, "fixture " + name);
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		} catch (final IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static ProgramReflection program(final String folder, final String vertex, final String fragment) {
		return ProgramLinker.link(ReflectionJson.read(VkStatesTest.fixture(folder, vertex + ".refl.json")),
				ReflectionJson.read(VkStatesTest.fixture(folder, fragment + ".refl.json")));
	}

	@Test
	void theProgramsOfTheCheckShareTheirLayouts() {
		final ProgramReflection lit = VkStatesTest.program(VkStatesTest.SAMPLE_FIXTURES, "litShadow.vert", "litShadow.frag");
		final ProgramReflection color = VkStatesTest.program(VkStatesTest.CHECK_FIXTURES, "color.vert", "color.frag");
		final ProgramReflection textured = VkStatesTest.program(VkStatesTest.CHECK_FIXTURES, "textured.vert", "textured.frag");
		final ProgramReflection depth = VkStatesTest.program(VkStatesTest.CHECK_FIXTURES, "textured.vert", "depth.frag");
		final ProgramReflection shadow = VkStatesTest.program(VkStatesTest.CHECK_FIXTURES, "textured.vert", "shadow.frag");
		final List<VkSetLayoutKey> litKeys = VkSetLayoutKey.program(lit);
		assertEquals(3, litKeys.size());
		assertEquals(List.of(new VkSetLayoutKey.Slot(0, Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, 1),
				new VkSetLayoutKey.Slot(1, Vk.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 12)), litKeys.get(0).slots(), "View and in_shadowMap[12]");
		assertEquals(1, litKeys.get(0).dynamicCount());
		assertEquals(4, litKeys.get(1).slots().size(), "three textures and the Material block");
		assertEquals(Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, litKeys.get(1).slots().get(3).descriptorType());
		assertEquals(0, litKeys.get(1).dynamicCount());
		// the Draw block of litShadow (lights) and of color (a tint) differ by their members, not for Vulkan
		assertEquals(litKeys.get(2), VkSetLayoutKey.program(color).get(2));
		assertEquals(VkSetLayoutKey.EMPTY, VkSetLayoutKey.program(color).get(0), "a set the program does not use");
		assertEquals(VkSetLayoutKey.program(textured), VkSetLayoutKey.program(depth), "a sampler2D is a sampler2D");
		assertEquals(VkSetLayoutKey.program(textured).get(1), VkSetLayoutKey.program(shadow).get(1), "the comparison is in the sampler, not the layout");
		final Set<VkSetLayoutKey> sets = new HashSet<>();
		final Set<List<VkSetLayoutKey>> layouts = new HashSet<>();
		for (final ProgramReflection one : List.of(lit, color, textured, depth, shadow)) {
			sets.addAll(VkSetLayoutKey.program(one));
			layouts.add(VkSetLayoutKey.program(one));
		}
		assertEquals(5, sets.size(), "empty, the set 0 and set 1 of litShadow, a ring block alone, a texture alone");
		assertEquals(4, layouts.size(), "textured and depth share theirs");
	}

	@Test
	void aSpirvModuleIsRecognised() {
		final byte[] module = { 0x03, 0x02, 0x23, 0x07, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0 };
		assertNull(VkPipelines.spirvProblem(module));
		assertTrue(VkPipelines.spirvProblem(new byte[8]).contains("shorter than its header"));
		assertTrue(VkPipelines.spirvProblem(new byte[21]).contains("whole number of words"));
		assertTrue(VkPipelines.spirvProblem("#version 450\nvoid main() {}\n".getBytes(StandardCharsets.UTF_8)).contains("first word"));
	}
}
