package com.runelitegraphicsmod;

final class SkyColorMath
{
	static final long TRANSITION_NANOS = 2_000_000_000L;

	static Integer defaultColor(Integer imported, Integer explicit)
	{
		return explicit != null ? explicit : imported == null ? null : skyDefault(imported);
	}

	// Lift imported fog colors and soften their saturation for a flat sky.
	static int skyDefault(int rgb)
	{
		// Some environments explicitly use black to hide the surrounding void.
		if ((rgb & 0xffffff) == 0) return 0;
		double r = (rgb >> 16 & 255) / 255.0, g = (rgb >> 8 & 255) / 255.0, b = (rgb & 255) / 255.0;
		double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
		double light = (max + min) / 2.0, delta = max - min;
		double saturation = delta == 0 ? 0 : delta / (1 - Math.abs(2 * light - 1));
		double hue = delta == 0 ? 0 : max == r ? ((g - b) / delta + 6) % 6
			: max == g ? (b - r) / delta + 2 : (r - g) / delta + 4;
		light = Math.min(1, light + 0.30);
		saturation *= 0.4467;
		double chroma = (1 - Math.abs(2 * light - 1)) * saturation;
		double x = chroma * (1 - Math.abs(hue % 2 - 1)), m = light - chroma / 2;
		double rr = hue < 1 ? chroma : hue < 2 ? x : hue < 4 ? 0 : hue < 5 ? x : chroma;
		double gg = hue < 1 ? x : hue < 3 ? chroma : hue < 4 ? x : 0;
		double bb = hue < 2 ? 0 : hue < 3 ? x : hue < 5 ? chroma : x;
		return (int) Math.round((rr + m) * 255) << 16
			| (int) Math.round((gg + m) * 255) << 8 | (int) Math.round((bb + m) * 255);
	}

	static int blend(int from, int to, long elapsed)
	{
		if (from == to || elapsed >= TRANSITION_NANOS) return to & 0xffffff;
		if (elapsed <= 0) return from & 0xffffff;
		double t = (double) elapsed / TRANSITION_NANOS;
		int result = 0;
		for (int shift = 0; shift <= 16; shift += 8)
		{
			int a = from >> shift & 255, b = to >> shift & 255;
			result |= (int) Math.round(a + (b - a) * t) << shift;
		}
		return result;
	}

	private SkyColorMath() { }
}
