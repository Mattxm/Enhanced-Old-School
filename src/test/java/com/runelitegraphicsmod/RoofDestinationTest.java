package com.runelitegraphicsmod;

import net.runelite.api.coords.LocalPoint;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class RoofDestinationTest
{
	@Test
	public void destinationChangesWaitForPlayerTileChanges()
	{
		RoofDestination destination = new RoofDestination();
		LocalPoint player = new LocalPoint(64, 64);
		LocalPoint first = new LocalPoint(320, 64);
		LocalPoint second = new LocalPoint(448, 64);

		assertNull(destination.update(false, player, () -> { throw new AssertionError("Read without movement"); }));
		assertEquals(first, destination.update(true, new LocalPoint(192, 64), () -> first));
		assertEquals(first, destination.update(false, new LocalPoint(200, 64), () -> second));
		assertEquals(second, destination.update(true, new LocalPoint(320, 64), () -> second));
		assertEquals(second, destination.update(false, new LocalPoint(324, 64), () -> null));
		assertNull(destination.update(true, new LocalPoint(320, 192), () -> null));
	}

	@Test
	public void arrivalClearsTheRevealEvenIfTheClientStillReportsTheDestination()
	{
		RoofDestination destination = new RoofDestination();
		LocalPoint clicked = new LocalPoint(448, 64);

		assertEquals(clicked, destination.update(true, new LocalPoint(320, 64), () -> clicked));
		assertNull(destination.update(true, new LocalPoint(432, 64), () -> clicked));
	}
}
