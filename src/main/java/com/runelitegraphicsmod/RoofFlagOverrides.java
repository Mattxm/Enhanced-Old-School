/*
 * Copyright (c) 2026, Enhanced Old School contributors
 * SPDX-License-Identifier: BSD-2-Clause
 */
package com.runelitegraphicsmod;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.Constants;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.plugins.roofremoval.RoofRemovalPlugin;

/** Applies the same bundled tile-flag corrections as RuneLite's Roof Removal plugin. */
final class RoofFlagOverrides
{
	private final Map<Integer, long[]> masks;

	private RoofFlagOverrides(Map<Integer, long[]> masks)
	{
		this.masks = masks;
	}

	static RoofFlagOverrides load(Gson gson) throws IOException
	{
		// Use RuneLite's copy, so its region corrections update with the client.
		InputStream stream = RoofRemovalPlugin.class.getResourceAsStream("overrides.jsonc");
		if (stream == null) throw new IOException("RuneLite roof override data is unavailable");
		try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
		{
			return fromJson(gson.fromJson(reader, JsonObject.class));
		}
	}

	static RoofFlagOverrides fromJson(JsonObject root)
	{
		Map<Integer, long[]> masks = new HashMap<>();
		for (Map.Entry<String, JsonElement> entry : root.entrySet())
		{
			int region = Integer.parseInt(entry.getKey());
			JsonArray areas = entry.getValue().getAsJsonArray();
			for (JsonElement element : areas)
			{
				JsonObject area = element.getAsJsonObject();
				int x1 = area.get("rx1").getAsInt(), x2 = area.get("rx2").getAsInt();
				int y1 = area.get("ry1").getAsInt(), y2 = area.get("ry2").getAsInt();
				int z1 = area.get("z1").getAsInt(), z2 = area.get("z2").getAsInt();
				if (x1 > x2 || y1 > y2 || z1 > z2) continue; // Matches RuneLite's empty-range behavior.
				if (x1 < 0 || x2 > 63 || y1 < 0 || y2 > 63 || z1 < 0 || z2 > 3)
					throw new IllegalArgumentException("Invalid roof override for region " + region);
				for (int plane = z1; plane <= z2; plane++)
				{
					long[] rows = masks.computeIfAbsent((region << 2) | plane, k -> new long[64]);
					for (int y = y1; y <= y2; y++)
						for (int x = x1; x <= x2; x++) rows[y] |= 1L << x;
				}
			}
		}
		return new RoofFlagOverrides(masks);
	}

	boolean contains(int region, int plane, int regionX, int regionY)
	{
		if (plane < 0 || plane > 3 || regionX < 0 || regionX > 63 || regionY < 0 || regionY > 63) return false;
		long[] rows = masks.get((region << 2) | plane);
		return rows != null && (rows[regionY] & (1L << regionX)) != 0;
	}

	void apply(Scene scene)
	{
		int[] regions = scene.getMapRegions();
		if (regions == null) return;

		boolean hasRegion = false;
		for (int region : regions)
		{
			for (int plane = 0; plane < 4; plane++)
			{
				if (masks.containsKey((region << 2) | plane)) { hasRegion = true; break; }
			}
			if (hasRegion) break;
		}
		if (!hasRegion) return;

		Tile[][][] tiles = scene.getExtendedTiles();
		byte[][][] flags = scene.getExtendedTileSettings();
		if (tiles == null || flags == null) return;
		for (int plane = 0; plane < Math.min(tiles.length, flags.length); plane++)
		{
			for (int x = 0; x < Math.min(tiles[plane].length, flags[plane].length); x++)
			{
				for (int z = 0; z < Math.min(tiles[plane][x].length, flags[plane][x].length); z++)
				{
					Tile tile = tiles[plane][x][z];
					if (tile == null) continue;
					WorldPoint world = WorldPoint.fromLocalInstance(scene, tile.getLocalLocation(), tile.getPlane());
					if (world != null && contains(world.getRegionID(), world.getPlane(), world.getRegionX(), world.getRegionY()))
						flags[plane][x][z] |= Constants.TILE_FLAG_UNDER_ROOF;
				}
			}
		}
	}
}
