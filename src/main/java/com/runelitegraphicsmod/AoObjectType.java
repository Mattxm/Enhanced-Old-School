package com.runelitegraphicsmod;

import net.runelite.api.Animation;
import net.runelite.api.DecorativeObject;
import net.runelite.api.DynamicObject;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.Renderable;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.ObjectID;

final class AoObjectType
{
	static final int WALL = 1;
	static final int DECORATION = 2;
	static final int GROUND_DECORATION = 4;
	static final int GAME_OBJECT = 8;
	// Reserved types shared with ao_surface.glsl.
	static final int PLAYER = 9;
	static final int NPC = 10;
	// Internal material marker; rendered to the surface buffer as GAME_OBJECT.
	static final int LAVA_FLOW = 11;
	static final int GAP_FLOOR = 13;
	static final int WATER = 14;
	static final int LAND_RECEIVER = 15;
	private static final int TEXTURE_BITS = 12;
	private static volatile java.util.Set<Integer> waterlineExcluded = java.util.Collections.emptySet();

	static void setWaterlineExcluded(String ids)
	{
		java.util.Set<Integer> parsed = new java.util.HashSet<>();
		if (ids != null)
		{
			for (String item : ids.split("[,\\s]+"))
			{
				try { parsed.add(Integer.parseInt(item)); }
				catch (NumberFormatException ignored) { }
			}
		}
		waterlineExcluded = java.util.Collections.unmodifiableSet(parsed);
	}

	static int withoutWaterline(int id, int type)
	{
		if (!waterlineExcluded.contains(id)) return type;
		switch (type)
		{
			case WALL: return 3;
			case DECORATION: return 5;
			case GROUND_DECORATION: return 6;
			case GAME_OBJECT: return 12;
			default: return type;
		}
	}

	private AoObjectType()
	{
	}

	static int of(TileObject object)
	{
		if (object instanceof WallObject)
		{
			return WALL;
		}
		if (object instanceof DecorativeObject)
		{
			return DECORATION;
		}
		if (object instanceof GroundObject)
		{
			return GROUND_DECORATION;
		}
		return object instanceof GameObject ? GAME_OBJECT : 0;
	}

	static boolean isLavaFlow(int objectId, Renderable renderable)
	{
		if (objectId == ObjectID.TZHAAR_LAVA_FLOW) return true;
		if (!(renderable instanceof DynamicObject)) return false;
		Animation animation = ((DynamicObject) renderable).getAnimation();
		return animation != null && animation.getId() == AnimationID.LAVA_FLOW;
	}

	static int packTexture(int texture, int type)
	{
		// Keep water depth available as a backdrop without treating the water as an object.
		int surface = type != LAVA_FLOW && TerrainBlender.isWaterTexture(texture - 1) ? WATER : type;
		return texture | surface << TEXTURE_BITS;
	}
}
