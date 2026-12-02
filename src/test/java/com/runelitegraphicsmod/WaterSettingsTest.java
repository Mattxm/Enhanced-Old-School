package com.runelitegraphicsmod;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class WaterSettingsTest
{
	@Test
	public void rippleSizeUsesRequestedScale()
	{
		assertEquals(200f, WaterSettings.scaled(0, 200, 400, 800), 0f);
		assertEquals(400f, WaterSettings.scaled(50, 200, 400, 800), 0f);
		assertEquals(800f, WaterSettings.scaled(100, 200, 400, 800), 0f);
	}

	@Test
	public void savedValuesMigrateToClosestSupportedSetting()
	{
		assertEquals(50, WaterSettings.normalized(250, 125, 250, 375));
		assertEquals(50, WaterSettings.normalized(125, 62.5f, 125, 187.5f));
		assertEquals(50, WaterSettings.normalized(20, 0, 20, 40));
		assertEquals(50, WaterSettings.normalized(20, 0, 20, 100));
		assertEquals(20f, WaterSettings.scaled(50, 0, 20, 100), 0f);
		assertEquals(100, WaterSettings.normalized(100, 0, 20, 40));
		assertEquals(0, WaterSettings.normalized(50, 200, 400, 800));
		assertEquals(400f, WaterSettings.scaled(
			WaterSettings.normalized(400, 200, 400, 800), 200, 400, 800), 0f);
	}
}
