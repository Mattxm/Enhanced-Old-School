package com.runelitegraphicsmod;

import java.util.ArrayList;
import java.util.List;
import com.runelitegraphicsmod.ShorelineDistance.Segment;
import com.runelitegraphicsmod.ShorelineDistance.SurfaceLookup;
import com.runelitegraphicsmod.ShorelineDistance.Vertex;
import org.junit.Test;
import static com.runelitegraphicsmod.ShorelineDistance.Surface.EMPTY;
import static com.runelitegraphicsmod.ShorelineDistance.Surface.LAND;
import static com.runelitegraphicsmod.ShorelineDistance.Surface.WATER;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ShorelineDistanceTest
{
	@Test
	public void emptyGapStillAnchorsTheBandToTheWater()
	{
		List<Segment> edges = eastEdge((x, z, y) -> x >= 192 ? LAND : EMPTY);
		assertEquals(1, edges.size());
		assertEquals(0.0, edges.get(0).distanceSquared(128, 64, 0), 0.0);
		assertEquals(1024.0, edges.get(0).distanceSquared(96, 64, 0), 0.0);
		assertTrue(Double.isInfinite(edges.get(0).distanceSquared(128, 64, 256)));
	}

	@Test
	public void waterAndUnloadedSpaceDoNotStartBands()
	{
		assertTrue(eastEdge((x, z, y) -> EMPTY).isEmpty());
		assertTrue(eastEdge((x, z, y) -> x < 200 ? WATER : LAND).isEmpty());
		assertTrue(eastEdge((x, z, y) -> x < 150 ? EMPTY : x < 200 ? WATER : LAND).isEmpty());
	}

	@Test
	public void aPartiallyConnectedEdgeOnlySeedsItsBankFacingSpan()
	{
		List<Segment> edges = eastEdge((x, z, y) -> z < 64 ? WATER : LAND);
		assertEquals(1, edges.size());
		assertEquals(0.0, edges.get(0).distanceSquared(128, 96, 0), 0.0);
		assertEquals(1024.0, edges.get(0).distanceSquared(128, 32, 0), 0.0);
	}

	@Test
	public void aSharedWaterVertexSetsTheExactStartOfTheExposedEdge()
	{
		List<Segment> edges = new ArrayList<>();
		ShorelineDistance.addEdgeSpans(edges, (x, z, y) -> z < 37 ? WATER : LAND,
			new Vertex(128, 0, 0), new Vertex(128, 0, 128), 1, new double[]{37 / 128.0, 1}, 2);

		assertEquals(1, edges.size());
		assertEquals(0.0, edges.get(0).distanceSquared(128, 37, 0), 0.0);
		assertEquals(1.0, edges.get(0).distanceSquared(128, 36, 0), 0.0);
	}

	@Test
	public void distantBankAcrossEmptySpaceIsDetected()
	{
		List<Segment> edges = eastEdge((x, z, y) -> x >= 288 ? LAND : EMPTY);
		assertEquals(1, edges.size());
		assertEquals(0.0, edges.get(0).distanceSquared(128, 64, 0), 0.0);
	}

	@Test
	public void distantBankAcrossMoreWaterDoesNotCreateAnEdge()
	{
		assertTrue(eastEdge((x, z, y) -> x < 270 ? EMPTY : x < 300 ? WATER : LAND).isEmpty());
	}

	private static List<Segment> eastEdge(SurfaceLookup lookup)
	{
		List<Segment> edges = new ArrayList<>();
		ShorelineDistance.addEdge(edges, lookup, new Vertex(128, 0, 0), new Vertex(128, 0, 128), 1);
		return edges;
	}
}
