package com.runelitegraphicsmod;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class LavaSettingsTest
{
	@Test
	public void desiredValuesAreMidpoints()
	{
		assertEquals(0.06f, LavaSettings.speed(50), 0.0001f);
		assertEquals(1.3f, LavaSettings.brightness(50), 0.0001f);
		assertEquals(50, LavaSettings.migrateSpeed(5));
		assertEquals(50, LavaSettings.migrateBrightness(65));
		assertEquals(50, LavaSettings.migrateSize(50, 65));
		assertEquals(232f, LavaSettings.size(50), 0f);
		assertEquals(50, LavaSettings.migrateEdgeReach(25));
		assertEquals(20, LavaSettings.darkSpotPercentFromNormalized(50));
		assertEquals(75, LavaSettings.bubbleCoveragePercentFromNormalized(50));
		assertEquals(0, LavaSettings.darkSpotPercentFromNormalized(0));
		assertEquals(100, LavaSettings.darkSpotPercentFromNormalized(100));
		assertEquals(0, LavaSettings.bubbleCoveragePercentFromNormalized(0));
		assertEquals(100, LavaSettings.bubbleCoveragePercentFromNormalized(100));
	}

	@Test
	public void endpointsAndPreviouslySavedValuesMigrate()
	{
		assertEquals(0, LavaSettings.migrateSpeed(0));
		assertEquals(100, LavaSettings.migrateSpeed(100));
		assertEquals(0, LavaSettings.migrateBrightness(0));
		assertEquals(100, LavaSettings.migrateBrightness(100));
		assertEquals(LavaSettings.migrateSize(50, 65), LavaSettings.migrateSize(65, 50));
		assertEquals(0.6f, LavaSettings.speed(LavaSettings.migrateSpeed(50)), 0.02f);
	}
}
