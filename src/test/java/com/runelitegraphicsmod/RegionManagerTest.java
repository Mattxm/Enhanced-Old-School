package com.runelitegraphicsmod;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RegionManagerTest
{
	@Test
	public void skyColorAreasResolveFromBundledDefinitions() throws Exception
	{
		try (var areasReader = new InputStreamReader(RegionManager.class.getResourceAsStream("area-catalog.json"), StandardCharsets.UTF_8);
			 var colorsReader = new InputStreamReader(RegionManager.class.getResourceAsStream("sky-area-classification.json"), StandardCharsets.UTF_8))
		{
			var areas = RegionManager.loadNamedAreas(new JsonParser().parse(areasReader).getAsJsonArray());
			var colors = new JsonParser().parse(colorsReader).getAsJsonArray();
			for (var color : colors)
			{
				String name = color.getAsJsonObject().get("area").getAsString();
				assertNotNull(name, areas.get(name));
			}
		}
	}

	@Test
	public void normalLassarAndShadowLassarHaveSeparateSkyAreas() throws Exception
	{
		try (var reader = new InputStreamReader(RegionManager.class.getResourceAsStream("area-catalog.json"), StandardCharsets.UTF_8))
		{
			var areas = RegionManager.loadNamedAreas(new JsonParser().parse(reader).getAsJsonArray());
			var mapping = new RegionManager.Mapping(0, 0, 0);
			assertTrue(areas.get("LASSAR_UNDERCITY_NORMAL").shows(mapping, 2600, 6400, 0));
			assertFalse(areas.get("LASSAR_UNDERCITY_SHADOW_REALM").shows(mapping, 2600, 6400, 0));
			assertTrue(areas.get("LASSAR_UNDERCITY_SHADOW_REALM").shows(mapping, 2344, 6400, 0));
		}
	}

	@Test
	public void importedAreasSelectFloorsAndKeepAdjacentVisibleTiles() throws Exception
	{
		var stream = RegionManager.class.getResourceAsStream("area-catalog.json");
		assertNotNull(stream);
		try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
		{
			var areas = RegionManager.loadAreas(new JsonParser().parse(reader).getAsJsonArray());
			assertEquals(333, areas.size());
			var lower = RegionManager.findArea(areas, 1312, 10212, 0);
			var upper = RegionManager.findArea(areas, 1312, 10212, 1);
			assertEquals("KARUULM_SLAYER_DUNGEON_PLANE_0", lower.name);
			assertEquals("KARUULM_SLAYER_DUNGEON_PLANE_1", upper.name);
			var mapping = new RegionManager.Mapping(1280, 10176, 0);
			assertTrue(upper.shows(mapping, 32, 36, 0)); // The floor below is explicitly visible.
			assertFalse(upper.shows(mapping, 32, 36, 2));
			assertEquals("Edgeville Dungeon & Varrock Sewers", RegionManager.findArea(areas, 3238, 9897, 0).name);
			var deathsOffice = RegionManager.findArea(areas, 3175, 5727, 0);
			assertNotNull(deathsOffice);
			assertEquals("DEATHS_OFFICE", deathsOffice.name);
			assertEquals("VARROCK_MUSEUM_BASEMENT", RegionManager.findArea(areas, 1750, 4950, 0).name);
			assertEquals("GUTANOTH_CAVE", RegionManager.findArea(areas, 2580, 9430, 0).name);
			assertEquals("FORTHOS_DUNGEON", RegionManager.findArea(areas, 1840, 9900, 0).name);
			assertEquals("LIGHTHOUSE_DUNGEON", RegionManager.findArea(areas, 2520, 4640, 0).name);
			var officeMapping = new RegionManager.Mapping(3120, 5672, 0);
			assertTrue(deathsOffice.shows(officeMapping, 44, 62, 0));
			assertTrue(deathsOffice.shows(officeMapping, 65, 47, 0));
			assertFalse(deathsOffice.shows(officeMapping, 43, 62, 0));
			assertFalse(deathsOffice.shows(officeMapping, 66, 47, 0));
		}
	}

	@Test
	public void onlyContiguousUnrotatedInstancesHaveAnAreaMapping()
	{
		int origin = (1 << 24) | (160 << 14) | (1272 << 3);
		int next = origin + (1 << 3);
		var mapping = RegionManager.Mapping.forInstance(new int[][][]{{{origin, next}}});
		assertNotNull(mapping);
		assertEquals(1280, mapping.x);
		assertEquals(10176, mapping.y);
		assertEquals(1, mapping.plane);
		assertNull(RegionManager.Mapping.forInstance(new int[][][]{{{origin, next | 2}}}));
		assertNull(RegionManager.Mapping.forInstance(new int[][][]{{{origin, next + 8}}}));
	}
}
