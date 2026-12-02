package com.runelitegraphicsmod;

import java.util.function.Supplier;
import net.runelite.api.coords.LocalPoint;

/** Samples movement destinations only on a player tile change. */
final class RoofDestination
{
	private LocalPoint destination;

	LocalPoint get()
	{
		return destination;
	}

	LocalPoint update(boolean tileChanged, LocalPoint player, Supplier<LocalPoint> readDestination)
	{
		if (readDestination == null)
		{
			clear();
		}
		else if (tileChanged)
		{
			destination = readDestination.get();
			if (destination != null && destination.getWorldView() == player.getWorldView()
				&& destination.getSceneX() == player.getSceneX() && destination.getSceneY() == player.getSceneY())
			{
				clear();
			}
		}
		return destination;
	}

	void clear()
	{
		destination = null;
	}
}
