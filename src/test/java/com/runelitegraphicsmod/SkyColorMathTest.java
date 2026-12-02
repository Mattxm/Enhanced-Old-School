package com.runelitegraphicsmod;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SkyColorMathTest
{
	@Test
	public void explicitDefaultsUseSavedColorsWithoutAdjustingThemAgain()
	{
		assertEquals(Integer.valueOf(0x714848), SkyColorMath.defaultColor(0x160707, 0x714848));
		assertEquals(Integer.valueOf(0x000000), SkyColorMath.defaultColor(null, 0));
		assertEquals(Integer.valueOf(0x4d828f), SkyColorMath.defaultColor(0x0b2f38, null));
		assertNull(SkyColorMath.defaultColor(null, null));
	}

	@Test
	public void preservesExplicitBlackDefaults()
	{
		assertEquals(0x000000, SkyColorMath.skyDefault(0x000000));
	}

	@Test
	public void lightensAndDesaturatesTheRequestedExample()
	{
		assertEquals(0x4d828f, SkyColorMath.skyDefault(0x0b2f38));
	}

	@Test
	public void blendUsesTwoSecondsRegardlessOfFrameRate()
	{
		assertEquals(0x000000, SkyColorMath.blend(0, 0xffffff, 0));
		assertEquals(0x808080, SkyColorMath.blend(0, 0xffffff, 1_000_000_000L));
		assertEquals(0xffffff, SkyColorMath.blend(0, 0xffffff, 2_000_000_000L));
	}
}
