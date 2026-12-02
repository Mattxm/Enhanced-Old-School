package com.runelitegraphicsmod;

final class WaterSettings
{
	private static final float BRIGHTNESS_MIDPOINT = 86f;

	private WaterSettings() { }

	static float brightness(int value)
	{
		return scaled(value, 0f, BRIGHTNESS_MIDPOINT, 200f) / 100f;
	}

	static int migrateBrightness(float multiplierPercent)
	{
		return normalized(multiplierPercent, 0f, BRIGHTNESS_MIDPOINT, 200f);
	}

	static float scaled(int value, float min, float midpoint, float max)
	{
		int bounded = Math.max(0, Math.min(100, value));
		return bounded <= 50 ? min + (midpoint - min) * bounded / 50f
			: midpoint + (max - midpoint) * (bounded - 50) / 50f;
	}

	static int normalized(float value, float min, float midpoint, float max)
	{
		float result = value <= midpoint ? 50f * (value - min) / (midpoint - min)
			: 50f + 50f * (value - midpoint) / (max - midpoint);
		return Math.max(0, Math.min(100, Math.round(result)));
	}
}
