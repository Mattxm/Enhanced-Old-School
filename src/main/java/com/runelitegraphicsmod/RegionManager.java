/*
 * Copyright (c) 2025, Adam <Adam@sigterm.info>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * Bundled named-area catalog used for map filtering and sky-region lookups.
 */
package com.runelitegraphicsmod;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Constants;
import net.runelite.api.Scene;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;

@Singleton
final class RegionManager
{
	private final List<Area> areas;
	private final Map<String, Area> namedAreas;

	@Inject
	RegionManager(Gson gson)
	{
		InputStream stream = RegionManager.class.getResourceAsStream("area-catalog.json");
		if (stream == null) throw new IllegalStateException("Area catalog is missing");
		try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
		{
			JsonArray definitions = gson.fromJson(reader, JsonArray.class);
			areas = loadAreas(definitions);
			namedAreas = loadNamedAreas(definitions);
		}
		catch (java.io.IOException ex)
		{
			throw new IllegalStateException("Could not read area catalog", ex);
		}
	}

	Area namedArea(String name) { return namedAreas.get(name); }

	boolean contains(Area area, WorldPoint point)
	{
		return area != null && point != null && area.bounds.contains(point.getX(), point.getY(), point.getPlane())
			&& contains(area.boxes, point.getX(), point.getY(), point.getPlane());
	}

	static Map<String, Area> loadNamedAreas(JsonArray source)
	{
		Map<String, JsonObject> definitions = new HashMap<>();
		for (JsonElement entry : source)
		{
			JsonObject definition = entry.getAsJsonObject();
			definitions.putIfAbsent(definition.get("name").getAsString(), definition);
		}
		Map<String, Area> result = new HashMap<>();
		Map<JsonObject, List<Box>> resolved = new java.util.IdentityHashMap<>();
		Set<String> names = new HashSet<>();
		for (JsonElement color : skyAreas("sky-area-classification.json"))
		{
			names.add(color.getAsJsonObject().get("area").getAsString());
		}
		for (JsonElement color : skyAreas("climate-sky-regions.json"))
		{
			for (JsonElement link : entries(color.getAsJsonObject(), "linkedAreas")) names.add(link.getAsString());
		}
		for (String name : names)
		{
			JsonObject definition = definitions.get(name);
			if (definition == null) throw new IllegalArgumentException("Unknown sky color area: " + name);
			List<Box> boxes = resolve(definition, definitions, resolved, new HashSet<>());
			if (!boxes.isEmpty()) result.put(name, new Area(name, boxes, List.of()));
		}
		return Map.copyOf(result);
	}

	private static JsonArray skyAreas(String resource)
	{
		InputStream stream = RegionManager.class.getResourceAsStream(resource);
		if (stream == null) throw new IllegalStateException("Missing sky color areas: " + resource);
		try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
		{
			return new com.google.gson.JsonParser().parse(reader).getAsJsonArray();
		}
		catch (java.io.IOException ex)
		{
			throw new IllegalStateException("Could not read sky color areas: " + resource, ex);
		}
	}

	Area activeRegion(Scene scene, Mapping mapping, WorldPoint player)
	{
		if (mapping == null || player == null) return null;
		int x = player.getX() - scene.getBaseX();
		int y = player.getY() - scene.getBaseY();
		if (x < 0 || x >= Constants.SCENE_SIZE || y < 0 || y >= Constants.SCENE_SIZE) return null;
		return findArea(areas, mapping.x + x, mapping.y + y, mapping.plane + player.getPlane());
	}

	static LocalPoint toMainWorld(WorldView mainView, LocalPoint local)
	{
		if (local == null || local.getWorldView() == mainView.getId()) return local;
		for (WorldEntity entity : mainView.worldEntities())
		{
			WorldView child = entity.getWorldView();
			if (child != null && child.getId() == local.getWorldView())
			{
				return entity.transformToMainWorld(local);
			}
		}
		return null;
	}

	static Area findArea(List<Area> areas, int x, int y, int plane)
	{
		// Keep the source order so a specific area takes precedence over a larger one.
		for (Area area : areas)
		{
			if (area.bounds.contains(x, y, plane) && contains(area.boxes, x, y, plane)) return area;
		}
		return null;
	}

	static final class Mapping
	{
		final int x, y, plane;

		Mapping(int x, int y, int plane)
		{
			this.x = x;
			this.y = y;
			this.plane = plane;
		}

		static Mapping forScene(Scene scene)
		{
			if (!scene.isInstance()) return new Mapping(scene.getBaseX(), scene.getBaseY(), 0);
			int[][][] chunks = scene.getInstanceTemplateChunks();
			return chunks == null ? null : forInstance(chunks);
		}

		static Mapping forInstance(int[][][] chunks)
		{
			Mapping mapping = null;
			for (int plane = 0; plane < chunks.length; plane++)
			{
				for (int x = 0; x < chunks[plane].length; x++)
				{
					for (int y = 0; y < chunks[plane][x].length; y++)
					{
						int chunk = chunks[plane][x][y];
						if (chunk == -1) continue;
						if ((chunk >> 1 & 3) != 0) return null;
						int baseX = ((chunk >> 14 & 1023) - x) << 3;
						int baseY = ((chunk >> 3 & 2047) - y) << 3;
						int basePlane = (chunk >> 24 & 3) - plane;
						if (mapping == null) mapping = new Mapping(baseX, baseY, basePlane);
						else if (mapping.x != baseX || mapping.y != baseY || mapping.plane != basePlane) return null;
					}
				}
			}
			return mapping;
		}
	}

	static final class Area
	{
		final String name;
		private final Box[] boxes, unhide;
		private final Box bounds;

		Area(String name, List<Box> boxes, List<Box> unhide)
		{
			this.name = name;
			this.boxes = boxes.toArray(new Box[0]);
			this.unhide = unhide.toArray(new Box[0]);
			Box extent = this.boxes[0];
			for (Box box : this.boxes) extent = extent.union(box);
			bounds = extent;
		}

		Box[] boxes() { return boxes; }

		boolean shows(Mapping mapping, int sceneX, int sceneY, int plane)
		{
			int x = mapping.x + sceneX, y = mapping.y + sceneY, z = mapping.plane + plane;
			return (bounds.contains(x, y, z) && contains(boxes, x, y, z)) || contains(unhide, x, y, z);
		}

		boolean hasLocalGapBounds()
		{
			// The overworld catch-all does not describe the outline of a local room.
			return !"MAINLAND".equals(name);
		}
	}

	private static boolean contains(Box[] boxes, int x, int y, int plane)
	{
		for (Box box : boxes)
		{
			if (box.contains(x, y, plane)) return true;
		}
		return false;
	}

	static final class Box
	{
		final int minX, minY, minPlane, maxX, maxY, maxPlane;

		Box(int x1, int y1, int plane1, int x2, int y2, int plane2)
		{
			minX = Math.min(x1, x2);
			minY = Math.min(y1, y2);
			minPlane = Math.min(plane1, plane2);
			maxX = Math.max(x1, x2);
			maxY = Math.max(y1, y2);
			maxPlane = Math.max(plane1, plane2);
		}

		boolean contains(int x, int y, int plane)
		{
			return x >= minX && x <= maxX && y >= minY && y <= maxY && plane >= minPlane && plane <= maxPlane;
		}

		Box union(Box other)
		{
			return new Box(Math.min(minX, other.minX), Math.min(minY, other.minY), Math.min(minPlane, other.minPlane),
				Math.max(maxX, other.maxX), Math.max(maxY, other.maxY), Math.max(maxPlane, other.maxPlane));
		}
	}

	static List<Area> loadAreas(JsonArray source)
	{
		Map<String, JsonObject> definitions = new HashMap<>();
		for (JsonElement entry : source)
		{
			JsonObject definition = entry.getAsJsonObject();
			definitions.putIfAbsent(definition.get("name").getAsString(), definition);
		}
		List<Area> result = new ArrayList<>();
		Map<JsonObject, List<Box>> resolved = new java.util.IdentityHashMap<>();
		for (JsonElement entry : source)
		{
			JsonObject definition = entry.getAsJsonObject();
			if (!definition.has("hideOtherAreas") || !definition.get("hideOtherAreas").getAsBoolean()) continue;
			String name = definition.get("name").getAsString();
			List<Box> boxes = resolve(definition, definitions, resolved, new HashSet<>());
			if (boxes.isEmpty()) throw new IllegalArgumentException("No bounds for area " + name);
			List<Box> unhide = new ArrayList<>();
			for (JsonElement box : entries(definition, "unhideAreas")) unhide.add(readBox(box.getAsJsonArray()));
			result.add(new Area(name, boxes, unhide));
		}
		return List.copyOf(result);
	}

	private static List<Box> resolve(JsonObject definition, Map<String, JsonObject> definitions,
		Map<JsonObject, List<Box>> resolved, Set<String> visiting)
	{
		List<Box> existing = resolved.get(definition);
		if (existing != null) return existing;
		String name = definition.get("name").getAsString();
		if (!visiting.add(name)) throw new IllegalArgumentException("Circular area reference: " + name);
		List<Box> boxes = new ArrayList<>();
		for (JsonElement box : entries(definition, "aabbs")) boxes.add(readBox(box.getAsJsonArray()));
		for (JsonElement region : entries(definition, "regions"))
		{
			int id = region.getAsInt();
			boxes.add(regionBox(id, id, Integer.MIN_VALUE, Integer.MAX_VALUE));
		}
		for (JsonElement value : entries(definition, "regionBoxes"))
		{
			JsonArray box = value.getAsJsonArray();
			int from = box.get(0).getAsInt();
			int to = box.size() >= 2 ? box.get(1).getAsInt() : from;
			int firstPlane = box.size() >= 3 ? box.get(2).getAsInt() : 0;
			int lastPlane = box.size() == 4 ? box.get(3).getAsInt() : box.size() == 3 ? firstPlane : Constants.MAX_Z - 1;
			boxes.add(regionBox(from, to, firstPlane, lastPlane));
		}
		for (JsonElement reference : entries(definition, "areas"))
		{
			JsonObject child = definitions.get(reference.getAsString());
			if (child == null) throw new IllegalArgumentException("Unknown area: " + reference.getAsString());
			boxes.addAll(resolve(child, definitions, resolved, visiting));
		}
		visiting.remove(name);
		resolved.put(definition, boxes);
		return boxes;
	}

	private static Iterable<JsonElement> entries(JsonObject definition, String key)
	{
		JsonElement value = definition.get(key);
		return value == null || value.isJsonNull() ? List.of() : value.getAsJsonArray();
	}

	private static Box readBox(JsonArray box)
	{
		int[] n = new int[box.size()];
		for (int i = 0; i < n.length; i++) n[i] = box.get(i).getAsInt();
		switch (n.length)
		{
			case 2: return new Box(n[0], n[1], Integer.MIN_VALUE, n[0], n[1], Integer.MAX_VALUE);
			case 3: return new Box(n[0], n[1], n[2], n[0], n[1], n[2]);
			case 4: return new Box(n[0], n[1], Integer.MIN_VALUE, n[2], n[3], Integer.MAX_VALUE);
			case 5: return new Box(n[0], n[1], n[4], n[2], n[3], n[4]);
			case 6: return new Box(n[0], n[1], n[2], n[3], n[4], n[5]);
			default: throw new IllegalArgumentException("Invalid area bounds: " + box);
		}
	}

	private static Box regionBox(int from, int to, int firstPlane, int lastPlane)
	{
		int x1 = from >>> 8, y1 = from & 255;
		int x2 = to >>> 8, y2 = to & 255;
		return new Box(Math.min(x1, x2) << 6, Math.min(y1, y2) << 6, firstPlane,
			((Math.max(x1, x2) + 1) << 6) - 1, ((Math.max(y1, y2) + 1) << 6) - 1, lastPlane);
	}
}
