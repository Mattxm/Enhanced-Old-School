package com.runelitegraphicsmod;

import org.junit.Test;
import static org.junit.Assert.*;

public class EnclosedGapsTest
{
	@Test public void acceptsWideEnclosedOpeningAcrossZoneBoundaries()
	{
		EnclosedGaps gaps = new EnclosedGaps((x, y) -> x >= 2 && x < 14 && y >= 3 && y < 8
			? EnclosedGaps.TileKind.GAP : EnclosedGaps.TileKind.LAND);
		for (int x = 2; x < 14; x++) for (int y = 3; y < 8; y++) assertTrue(gaps.contains(x, y));
	}

	@Test public void rejectsOpenOrExcessivelyLargeRegions()
	{
		EnclosedGaps open = new EnclosedGaps((x, y) -> x == 4 ? EnclosedGaps.TileKind.EXCLUDED
			: x >= 0 && x < 4 && y >= 0 && y < 3 ? EnclosedGaps.TileKind.GAP : EnclosedGaps.TileKind.LAND);
		assertFalse(open.contains(1, 1));
		EnclosedGaps large = new EnclosedGaps((x, y) -> x >= 0 && x < 20 && y >= 0 && y < 20
			? EnclosedGaps.TileKind.GAP : EnclosedGaps.TileKind.LAND);
		assertFalse(large.contains(10, 10));
	}
}
