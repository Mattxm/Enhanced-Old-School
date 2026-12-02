package com.runelitegraphicsmod;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

/** Bounded connected-component check used only while scene geometry is built. */
final class EnclosedGaps
{
	enum TileKind { GAP, LAND, EXCLUDED }
	private static final int MAX_TILES = 256;
	private final BiFunction<Integer, Integer, TileKind> classify;
	private final Map<Long, Boolean> results = new HashMap<>();

	EnclosedGaps(BiFunction<Integer, Integer, TileKind> classify) { this.classify = classify; }

	boolean contains(int x, int y)
	{
		long start = key(x, y);
		Boolean known = results.get(start);
		if (known != null) return known;
		Map<Long, int[]> visited = new HashMap<>();
		ArrayDeque<int[]> queue = new ArrayDeque<>();
		int[] first = {x, y};
		visited.put(start, first);
		queue.add(first);
		boolean enclosed = true;
		while (!queue.isEmpty() && enclosed)
		{
			int[] tile = queue.remove();
			int[] dx = {1, -1, 0, 0}, dy = {0, 0, 1, -1};
			for (int i = 0; i < 4; i++)
			{
				int nx = tile[0] + dx[i], ny = tile[1] + dy[i];
				long key = key(nx, ny);
				if (visited.containsKey(key)) continue;
				TileKind kind = classify.apply(nx, ny);
				if (kind == TileKind.EXCLUDED) { enclosed = false; break; }
				if (kind == TileKind.LAND) continue;
				Boolean prior = results.get(key);
				if (prior != null) { enclosed = prior; if (!enclosed) break; continue; }
				if (visited.size() >= MAX_TILES) { enclosed = false; break; }
				int[] next = {nx, ny};
				visited.put(key, next);
				queue.add(next);
			}
		}
		for (long key : visited.keySet()) results.put(key, enclosed);
		return enclosed;
	}

	private static long key(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }
}
