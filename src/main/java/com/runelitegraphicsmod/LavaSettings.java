package com.runelitegraphicsmod;

final class LavaSettings
{
	private LavaSettings() { }

	static float size(int value)
	{
		return WaterSettings.scaled(value, 70, 232, 640);
	}

	static float speed(int value)
	{
		return WaterSettings.scaled(value, 0, 0.06f, 1.8f);
	}

	static float brightness(int value)
	{
		return WaterSettings.scaled(value, 0, 1.3f, 2);
	}

	static int migrateEdgeReach(int oldValue)
	{
		return WaterSettings.normalized(WaterSettings.scaled(oldValue, 32, 112, 192), 32, 72, 192);
	}

	static int darkSpotPercentFromNormalized(int value)
	{
		return Math.round(WaterSettings.scaled(value, 0, 0.2f, 1) * 100);
	}

	static int bubbleCoveragePercentFromNormalized(int value)
	{
		return Math.round(WaterSettings.scaled(value, 0, 0.75f, 1) * 100);
	}

	static int migrateSize(int minimum, int maximum)
	{
		float oldMinimum = WaterSettings.scaled(minimum, 70, 160, 640);
		float oldMaximum = WaterSettings.scaled(maximum, 70, 160, 640);
		return WaterSettings.normalized((oldMinimum + oldMaximum) * 0.5f, 70, 232, 640);
	}

	static int migrateSpeed(int oldValue)
	{
		return WaterSettings.normalized(WaterSettings.scaled(oldValue, 0, 0.6f, 1.8f), 0, 0.06f, 1.8f);
	}

	static int migrateBrightness(int oldValue)
	{
		return WaterSettings.normalized(WaterSettings.scaled(oldValue, 0, 1, 2), 0, 1.3f, 2);
	}
}
