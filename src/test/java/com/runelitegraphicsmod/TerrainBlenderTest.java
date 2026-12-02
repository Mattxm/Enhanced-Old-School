package com.runelitegraphicsmod;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TerrainBlenderTest
{
	@Test
	public void classifiesTheTexturelessBlueOverlayOnItsOwnFaces()
	{
		assertTrue(TerrainBlender.isWaterPaint(-1, 158));
		assertTrue(TerrainBlender.isWaterPaint(-1, 41));
		assertTrue(TerrainBlender.isWaterFace(-1, 41, 2, 1));
		assertFalse(TerrainBlender.isWaterFace(-1, 41, 2, 0));
		assertFalse(TerrainBlender.isWaterPaint(20, 41));
		for (int overlay : new int[]{181, 201})
		{
			assertTrue(TerrainBlender.isWaterPaint(-1, overlay));
			assertTrue(TerrainBlender.isWaterFace(-1, overlay, 2, 1));
			assertFalse(TerrainBlender.isWaterFace(-1, overlay, 2, 0));
			assertFalse(TerrainBlender.isWaterPaint(20, overlay));
		}
		assertTrue(TerrainBlender.isWaterPaint(-1, 151));
		assertTrue(TerrainBlender.isWaterFace(-1, 151, 2, 1));
		assertFalse(TerrainBlender.isWaterFace(-1, 151, 2, 0));
		assertTrue(TerrainBlender.isWaterPaint(-1, 156));
		assertTrue(TerrainBlender.isWaterFace(-1, 156, 2, 1));
		assertFalse(TerrainBlender.isWaterFace(-1, 156, 2, 0));
		assertTrue(TerrainBlender.isWaterFace(-1, 158, 2, 1));
		assertFalse(TerrainBlender.isWaterFace(-1, 158, 2, 0));
		assertFalse(TerrainBlender.isWaterPaint(-1, 81));
		assertFalse(TerrainBlender.isWaterPaint(20, 158));
		assertTrue(TerrainBlender.isWaterFace(135, 81, 2, 0));
	}

	@Test
	public void weightsTheSharedCornerMoreHeavily()
	{
		int corner = hsl(10, 3, 40);
		int opposite = hsl(10, 3, 52);
		int[] colors = {corner, opposite, corner, opposite, corner, opposite, corner, opposite};
		assertEquals(hsl(10, 3, 45), TerrainBlender.averageColors(colors, 0b1111));
	}

	@Test
	public void rejectsStrongColorBoundariesAndUndrawnColors()
	{
		int[] colors = new int[8];
		Arrays.fill(colors, hsl(10, 3, 40));
		for (int protectedColor : new int[]{hsl(16, 3, 40), hsl(10, 6, 40), hsl(10, 3, 65), 12345678, 0})
		{
			colors[7] = protectedColor;
			assertEquals(TerrainBlender.NO_BLEND, TerrainBlender.averageColors(colors, 0b1111));
		}
	}

	@Test
	public void similarUnderlaysCanBlendIndependentlyOfProtectedQuadrants()
	{
		int grass = hsl(10, 3, 40);
		int nearGrass = hsl(11, 3, 46);
		int[] colors = {grass, grass, nearGrass, nearGrass, 0, 0, 0, 0};
		assertEquals(hsl(11, 3, 43), TerrainBlender.averageColors(colors, 0b0011));
		int first = TerrainBlender.landSurface(48, 0, grass, grass, nearGrass, nearGrass);
		int second = TerrainBlender.landSurface(68, 0, grass, grass, nearGrass, nearGrass);
		assertTrue(TerrainBlender.compatibleGroup(0b0011, new int[]{first, second, 0, 0}, new int[]{-1, -1, -1, -1}, colors));
	}

	@Test
	public void preservesThePathFaceInAMixedGrassTile()
	{
		int green = hsl(13, 3, 45);
		int grass = TerrainBlender.landFaceSurface(2, 0, 48, 117, green, green, green);
		int path = TerrainBlender.landFaceSurface(2, 1, 48, 117, green, green, green);
		assertEquals(-96, grass);
		assertEquals(-235, path);
		int[] colors = {green, green, green, green, 0, 0, 0, 0};
		assertFalse(TerrainBlender.compatibleGroup(0b0011, new int[]{grass, path, 0, 0}, new int[]{-1, -1, -1, -1}, colors));
	}

	@Test
	public void neutralAndRedSurfacesAreNotFilteredByAbsoluteHue()
	{
		int[] colors = {hsl(63, 4, 50), hsl(63, 4, 50), hsl(1, 4, 50), hsl(1, 4, 50), 0, 0, 0, 0};
		assertEquals(hsl(0, 4, 50), TerrainBlender.averageColors(colors, 0b0011));
		int snow = hsl(39, 0, 115);
		assertEquals(-604, TerrainBlender.landSurface(302, 0, snow, snow, snow, snow));
	}

	@Test
	public void texturedLandRequiresTheSameMaterialAndTexture()
	{
		int[] colors = {50, 52, 55, 55, 0, 0, 0, 0};
		int[] materials = {-110, -110, 0, 0};
		assertTrue(TerrainBlender.compatibleGroup(0b0011, materials, new int[]{7, 7, -1, -1}, colors));
		assertFalse(TerrainBlender.compatibleGroup(0b0011, materials, new int[]{7, 8, -1, -1}, colors));
		assertFalse(TerrainBlender.compatibleGroup(0b0011, new int[]{-110, -112, 0, 0}, new int[]{7, 7, -1, -1}, colors));
	}

	@Test
	public void interpolatesSliverColorWithoutBorrowingDirtOrLightness()
	{
		int original = hsl(10, 3, 35);
		int grass = TerrainBlender.tagLandColor(hsl(14, 3, 70), -1);
		int dirt = TerrainBlender.tagLandColor(hsl(8, 3, 50), -3);
		int[] corners = {dirt, TerrainBlender.NO_BLEND, grass, TerrainBlender.NO_BLEND};
		int result = TerrainBlender.interpolateLandColor(corners, 64, 0, original, -1);
		assertEquals(hsl(12, 3, 35), TerrainBlender.blendForTexture(result, 0));
	}

	@Test
	public void waterBlendIncludesEverySelectedTileAcrossTextureFamilies()
	{
		int[] textures = {130, 130, 25, 208};
		assertTrue(TerrainBlender.isWaterTexture(130));
		assertTrue(TerrainBlender.isWaterTexture(25));
		assertTrue(TerrainBlender.isWaterTexture(208));
		int water = TerrainBlender.packWaterTextures(textures, 0b1111);
		assertEquals(131 | 131 << 8 | 26 << 16 | 209 << 24, water);
		assertEquals(131 | 131 << 8, TerrainBlender.packWaterTextures(textures, 0b0011));
		assertEquals(0, TerrainBlender.packWaterTextures(textures, 0));
		assertEquals(0, TerrainBlender.blendForTexture(hsl(10, 3, 40), 131));
	}

	private static int hsl(int hue, int saturation, int lightness)
	{
		return hue << 10 | saturation << 7 | lightness;
	}
}
