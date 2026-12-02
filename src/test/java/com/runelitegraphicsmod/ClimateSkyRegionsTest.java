package com.runelitegraphicsmod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.geom.Area;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import net.runelite.api.coords.WorldPoint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ClimateSkyRegionsTest
{
	@Test
	public void explicitSkyClassificationTakesPrecedenceOverMapCoordinates()
	{
		var vampyrium = new WorldPoint(2500, 7800, 0);
		assertTrue(SkyColorEditor.usesCaveSky(vampyrium, null));
		assertFalse(SkyColorEditor.usesCaveSky(vampyrium, false));
		var surfacePoint = new WorldPoint(3200, 3200, 0);
		assertFalse(SkyColorEditor.usesCaveSky(surfacePoint, null));
		assertTrue(SkyColorEditor.usesCaveSky(surfacePoint, true));
		assertTrue(SkyColorEditor.usesCaveSky(new WorldPoint(3200, 4200, 0), null));
	}

	@Test
	public void cavePolygonsPreserveSourceCoverageOnEveryPlane() throws Exception
	{
		var legacy = RegionManager.loadNamedAreas(resource("area-catalog.json"));
		Map<String, Area[]> outlines = new HashMap<>();
		Area[] vampyrium = {new Area(), new Area(), new Area(), new Area()};
		Set<String> ids = new HashSet<>();
		for (JsonElement item : resource("climate-sky-regions.json"))
		{
			var entry = item.getAsJsonObject();
			String id = entry.get("id").getAsString();
			assertTrue("Duplicate id: " + id, ids.add(id));
			if (entry.has("linkedAreas"))
			{
				for (JsonElement link : entry.getAsJsonArray("linkedAreas"))
				{
					String linkedArea = link.getAsString();
					assertNotNull(id + " links to " + linkedArea, legacy.get(linkedArea));
				}
			}
			Polygon polygon = new Polygon();
			for (JsonElement vertex : entry.getAsJsonArray("vertices"))
			{
				JsonArray pair = vertex.getAsJsonArray();
				polygon.addPoint(pair.get(0).getAsInt(), pair.get(1).getAsInt());
			}
			assertTrue("Invalid outline: " + id, SkyColorEditor.validShape(polygon));
			if ("zanaris".equals(id))
			{
				Area expected = bounds(legacy.get("ZANARIS"), 0);
				expected.exclusiveOr(new Area(polygon));
				assertTrue("Zanaris must cover the city and hideout without including the adjoining lair", expected.isEmpty());
			}
			if (entry.has("group") && "Vampyrium".equals(entry.get("group").getAsString()))
			{
				for (JsonElement plane : entry.getAsJsonArray("planes"))
				{
					vampyrium[plane.getAsInt()].add(new Area(polygon));
				}
			}
			if (!entry.has("source")) continue;
			String source = entry.get("source").getAsString();
			Area[] planes = outlines.computeIfAbsent(source, key -> new Area[]{new Area(), new Area(), new Area(), new Area()});
			for (JsonElement plane : entry.getAsJsonArray("planes"))
			{
				planes[plane.getAsInt()].add(new Area(polygon));
			}
		}
		assertEquals(15, outlines.size());
		outlines.forEach((name, actual) -> {
			RegionManager.Area source = legacy.get(name);
			assertNotNull(name, source);
			for (int plane = 0; plane < actual.length; plane++)
			{
				Area expected = bounds(source, plane);
				expected.exclusiveOr(actual[plane]);
				assertTrue(name + " plane " + plane, expected.isEmpty());
			}
		});
		for (int plane = 0; plane < vampyrium.length; plane++)
		{
			Area expected = bounds(legacy.get("VAMPYRIUM"), plane);
			expected.add(bounds(legacy.get("VAMPYRIUM_CASTLE_DRAKAN_ROOF"), plane));
			expected.exclusiveOr(vampyrium[plane]);
			assertTrue("Vampyrium plane " + plane, expected.isEmpty());
		}
	}

	private static Area bounds(RegionManager.Area source, int plane)
	{
		Area expected = new Area();
		for (RegionManager.Box box : source.boxes())
		{
			if (plane < box.minPlane || plane > box.maxPlane) continue;
			expected.add(new Area(new Rectangle(box.minX, box.minY,
				box.maxX - box.minX + 1, box.maxY - box.minY + 1)));
		}
		return expected;
	}

	private static JsonArray resource(String name) throws Exception
	{
		try (var reader = new InputStreamReader(ClimateSkyRegionsTest.class.getResourceAsStream(name), StandardCharsets.UTF_8))
		{
			return new JsonParser().parse(reader).getAsJsonArray();
		}
	}
}
