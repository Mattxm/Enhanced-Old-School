package com.runelitegraphicsmod;

import net.runelite.client.plugins.gpu.Mat4;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WaterBackdropTest
{
	@Test
	public void rejectsWaterOnlyWhenTheWholeBoxIsOutsideAClipPlane()
	{
		WaterBackdrop backdrop = new WaterBackdrop();
		backdrop.beginFrame();
		backdrop.setProjection(Mat4.identity(), 0, 0, 800, 600);

		assertFalse(backdrop.includeWater(new int[]{2, 0, 0, 4, 1, 1}, 0, 0, null));
		assertFalse(backdrop.includeWater(new int[]{0, -4, 0, 1, -2, 1}, 0, 0, null));
		assertTrue(backdrop.includeWater(new int[]{-2, -2, 0, 2, 2, 1}, 0, 0, null));
	}

	@Test
	public void childWorldWaterUsesTheSameTransformAsItsDrawPass()
	{
		WaterBackdrop backdrop = new WaterBackdrop();
		backdrop.beginFrame();
		float[] projection = Mat4.scale(0.5f, 1, 1);
		backdrop.setProjection(projection, 0, 0, 800, 600);
		float[] childProjection = new float[16];
		backdrop.transformProjection(Mat4.translate(-4, 0, 0), childProjection);

		int[] bounds = {3, 0, 0, 4, 1, 1};
		assertFalse(backdrop.includeWater(bounds, 0, 0, null));
		assertTrue(backdrop.includeWater(bounds, 0, 0, childProjection));
		assertEquals(60_000L, backdrop.calculateCopyRegions(800, 600, 0));
	}

	@Test
	public void cameraCrossingWaterCopiesTheClippedBounds()
	{
		WaterBackdrop backdrop = new WaterBackdrop();
		backdrop.beginFrame();
		backdrop.setProjection(Mat4.projection(2, 2, 50), 0, 0, 800, 600);

		assertFalse(backdrop.includeWater(new int[]{10, -10, -100, 20, 10, 90}, 0, 0, null));
		assertTrue(backdrop.includeWater(new int[]{10, -10, -100, 20, 10, 200}, 0, 0, null));
		long pixels = backdrop.calculateCopyRegions(800, 600, 0);
		assertTrue("The copy must include the projected near-plane edges", pixels >= 3_600);
		assertTrue("The copy must exclude unrelated parts of the framebuffer", pixels < 4_000);
	}
}
