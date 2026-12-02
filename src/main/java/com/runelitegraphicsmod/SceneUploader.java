/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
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
 */
package com.runelitegraphicsmod;

import java.util.HashSet;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Set;
import net.runelite.api.Constants;
import net.runelite.api.DecorativeObject;
import net.runelite.api.DynamicObject;
import net.runelite.api.GameObject;
import net.runelite.api.GroundObject;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.Renderable;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.WorldView;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.callback.RenderCallbackManager;

class SceneUploader
{
	private static final int WATER_PAINT_FLAG = 1 << 10;
	private static final int WATER_COLOR_SHIFT = 18;
	private static final int BAXTORIAN_RIVER_COLOR = 1;
	private static final int POND_COLOR = 1;
	private static final int SWAMP_COLOR = 2;
	private static final int FALLS_RIVER_COLOR = 3;
	private static final int FALLS_ORIGINAL_COLOR = 4;
	private static final int CAVE_ORIGINAL_COLOR = 5;
	private static final int DARK_CAVE_ORIGINAL_COLOR = 6;
	private static final RegionManager.Box BAXTORIAN_FALLS = new RegionManager.Box(2499, 3462, 0, 2525, 3488, 0);
	// Same bounds as EARTHBOUND_CAVERN in the area catalog.
	private static final RegionManager.Box EARTHBOUND_CAVERN = new RegionManager.Box(1344, 9664, 0, 1407, 9747, 3);
	private final int[] modelLocalXI;
	private final int[] modelLocalYI;
	private final int[] modelLocalZI;

	private final float[] u, v;

	private final RenderCallbackManager renderCallbackManager;
	private final GraphicsModConfig config;
	private final TerrainBlender terrainBlender = new TerrainBlender();
	private final ShorelineDistance shorelineDistance = new ShorelineDistance();
	private final ShorelineDistance lavaEdges = new ShorelineDistance(true);
	private final BitSet lavaTiles = new BitSet(4 * 64);
	private final BitSet shorelineWaterTiles = new BitSet(4 * 64);
	private int[] waterBounds;
	private int[] waterRanges = new int[16];
	private int waterRangeCount;
	private final int[] modelBlendColors = new int[4];
	private int basex, basez, rid, level;
	private RegionManager.Area visibleArea;
	private RegionManager.Mapping areaMapping;
	private int areaSceneOffset;

	SceneUploader(RenderCallbackManager renderCallbackManager, GraphicsModConfig config)
	{
		this.renderCallbackManager = renderCallbackManager;
		this.config = config;
		modelLocalXI = new int[ModelUploader.MAX_VERTEX_COUNT];
		modelLocalYI = new int[ModelUploader.MAX_VERTEX_COUNT];
		modelLocalZI = new int[ModelUploader.MAX_VERTEX_COUNT];
		u = new float[3];
		v = new float[3];
	}

	Zone.Geometry buildZone(Scene scene, Zone zone, int x, int z, RegionManager.Area area, RegionManager.Area gapRegion,
		RegionManager.Mapping mapping)
	{
		zoneSize(scene, zone, x, z, area, mapping);
		Zone.Geometry geometry = new Zone.Geometry(zone.sizeO, zone.sizeA);
		uploadZone(scene, zone, x, z, gapRegion, geometry);
		return geometry;
	}

	private void zoneSize(Scene scene, Zone zone, int mzx, int mzz, RegionManager.Area area, RegionManager.Mapping mapping)
	{
		setArea(scene, area, mapping);
		Tile[][][] tiles = scene.getExtendedTiles();

		for (int z = 3; z >= 0; --z)
		{
			for (int xoff = 0; xoff < 8; ++xoff)
			{
				for (int zoff = 0; zoff < 8; ++zoff)
				{
					int x = (mzx << 3) + xoff;
					int y = (mzz << 3) + zoff;
					Tile t = tiles[z][x][y];
					if (t != null && showsTile(t, x, y))
					{
						zoneSize(zone, t);
					}
				}
			}
		}
		zone.hasBackground = scene.getWorldViewId() == WorldView.TOPLEVEL && (!(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && config.experimentGapFiller()) && zone.sizeO > 0;
		if (zone.hasBackground)
		{
			zone.sizeO += 8 * 8 * 2;
		}
	}

	private void setArea(Scene scene, RegionManager.Area area, RegionManager.Mapping mapping)
	{
		visibleArea = area;
		areaMapping = mapping;
		areaSceneOffset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
	}

	private boolean showsTile(Tile tile, int x, int y)
	{
		return visibleArea == null || visibleArea.shows(areaMapping, x - areaSceneOffset, y - areaSceneOffset, tile.getPlane());
	}

	private void uploadZone(Scene scene, Zone zone, int mzx, int mzz, RegionManager.Area gapRegion, Zone.Geometry geometry)
	{
		terrainBlender.startZone(mzx, mzz);
		shorelineDistance.startZone();
		lavaEdges.startZone();
		lavaTiles.clear();
		shorelineWaterTiles.clear();
		waterBounds = null;
		waterRangeCount = 0;
		int[][][] roofs = scene.getRoofs();
		Set<Integer> roofIds = new HashSet<>();

		var vb = geometry.opaque != null ? new GpuIntBuffer(geometry.opaque) : null;
		var ab = geometry.alpha != null ? new GpuIntBuffer(geometry.alpha) : null;

		for (int level = 0; level <= 3; ++level)
		{
			for (int xoff = 0; xoff < 8; ++xoff)
			{
				for (int zoff = 0; zoff < 8; ++zoff)
				{
					int rid = roofs[level][(mzx << 3) + xoff][(mzz << 3) + zoff];
					if (rid > 0)
					{
						roofIds.add(rid);
					}
				}
			}
		}

		// Roof-edge objects may be anchored just outside the tiles flagged as
		// roofs. Include their inferred group before allocating range buffers.
		if (!(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && config.roofMode() != GraphicsModConfig.RoofMode.OFF && scene.getWorldViewId() == WorldView.TOPLEVEL)
		{
			for (int mapLevel = 1; mapLevel < roofs.length; mapLevel++)
			{
				for (int x = mzx << 3; x < (mzx + 1) << 3; x++)
				{
					for (int z = mzz << 3; z < (mzz + 1) << 3; z++)
					{
						int inferred = roofEdgeGroup(scene, mapLevel, x, z);
						if (inferred > 0) roofIds.add(inferred);
					}
				}
			}
		}

		zone.rids = new int[4][roofIds.size()];
		zone.roofStart = new int[4][roofIds.size()];
		zone.roofEnd = new int[4][roofIds.size()];
		zone.roofMeshes.clear();
		zone.hoverMeshes.clear();

		for (int level = 0; level <= 3; ++level)
		{
			this.level = level;

			if (level == 0)
			{
				uploadZoneLevel(scene, zone, mzx, mzz, level, false, roofIds, vb, ab);
				uploadZoneLevel(scene, zone, mzx, mzz, level, true, roofIds, vb, ab);
				uploadZoneLevel(scene, zone, mzx, mzz, 1, true, roofIds, vb, ab);
				uploadZoneLevel(scene, zone, mzx, mzz, 2, true, roofIds, vb, ab);
				uploadZoneLevel(scene, zone, mzx, mzz, 3, true, roofIds, vb, ab);
			}
			else
			{
				uploadZoneLevel(scene, zone, mzx, mzz, level, false, roofIds, vb, ab);
			}

			if (vb != null)
			{
				zone.levelOffsets[level] = vb.getBuffer().position();
			}
		}
		// Keep the background out of the ordinary terrain draw ranges.
		if (zone.hasBackground && vb != null)
		{
			uploadExperimentalBackground(scene, zone, mzx, mzz, vb, gapRegion);
		}
		zone.waterBounds = waterBounds;
		zone.waterRanges = waterRangeCount == 0 ? null : Arrays.copyOf(waterRanges, waterRangeCount);
		zone.shorelineSegments = shorelineDistance.packZone(scene, mzx, mzz, shorelineWaterTiles);
		zone.lavaSegments = lavaEdges.packZone(scene, mzx, mzz, lavaTiles);
	}

	private void uploadExperimentalBackground(Scene scene, Zone zone, int zx, int zz, GpuIntBuffer buffer, RegionManager.Area gapRegion)
	{
		int start = buffer.getBuffer().position();
		int[][] heights = scene.getTileHeights()[0];
		Tile[][] tiles = scene.getExtendedTiles()[0];
		short[][] overlays = scene.getOverlayIds()[0];
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int baseX = zx << 3, baseZ = zz << 3;
		boolean needsTerrainSupport = gapRegion == null || !gapRegion.hasLocalGapBounds();
		EnclosedGaps enclosedGaps = needsTerrainSupport ? new EnclosedGaps((x, z) ->
		{
			BackgroundTerrain terrain = backgroundTerrain(scene, tiles, overlays, x, z, offset, gapRegion);
			return terrain == BackgroundTerrain.GAP ? EnclosedGaps.TileKind.GAP
				: terrain == BackgroundTerrain.LAND ? EnclosedGaps.TileKind.LAND : EnclosedGaps.TileKind.EXCLUDED;
		}) : null;
		long remaining = 0L;
		for (int x = 0; x < 8; x++)
		{
			for (int z = 0; z < 8; z++)
			{
				int sx = baseX + x, sz = baseZ + z;
				if (sx == 0 || sz == 0 || sx + 1 >= heights.length || sz + 1 >= heights[sx].length) continue;
				BackgroundTerrain terrain = backgroundTerrain(scene, tiles, overlays, sx, sz, offset, gapRegion);
				if (terrain != BackgroundTerrain.GAP) continue;
				if (needsTerrainSupport && (!hasBackgroundSupport(scene, tiles, overlays, sx, sz, offset, 1, 0, gapRegion)
					|| !hasBackgroundSupport(scene, tiles, overlays, sx, sz, offset, -1, 0, gapRegion)
					|| !hasBackgroundSupport(scene, tiles, overlays, sx, sz, offset, 0, 1, gapRegion)
					|| !hasBackgroundSupport(scene, tiles, overlays, sx, sz, offset, 0, -1, gapRegion))
					&& !enclosedGaps.contains(sx, sz)) continue;
				remaining |= 1L << (x * 8 + z);
			}
		}
		while (remaining != 0L)
		{
			int tile = Long.numberOfTrailingZeros(remaining);
			int x = tile / 8, z = tile % 8;
			int sx = baseX + x, sz = baseZ + z;
			int endX = x + 1, endZ = z + 1;
			long row = 1L << z;
			int height = heights[sx][sz];
			if (isFlatBackgroundTile(heights, sx, sz, height))
			{
				while (endZ < 8 && (remaining & (1L << (x * 8 + endZ))) != 0
					&& isFlatBackgroundTile(heights, sx, baseZ + endZ, height))
				{
					row |= 1L << endZ++;
				}
				while (endX < 8 && ((remaining >>> (endX * 8)) & row) == row)
				{
					int testZ = z;
					while (testZ < endZ && isFlatBackgroundTile(heights, baseX + endX, baseZ + testZ, height)) testZ++;
					if (testZ < endZ) break;
					endX++;
				}
			}
			for (int i = x; i < endX; i++) remaining &= ~(row << (i * 8));
			int west = x * Perspective.LOCAL_TILE_SIZE, south = z * Perspective.LOCAL_TILE_SIZE;
			int east = endX * Perspective.LOCAL_TILE_SIZE, north = endZ * Perspective.LOCAL_TILE_SIZE;
			int ex = baseX + endX, ez = baseZ + endZ;
			putGapFloorVertex(buffer, east, heights[ex][ez], north);
			putGapFloorVertex(buffer, west, heights[sx][ez], north);
			putGapFloorVertex(buffer, east, heights[ex][sz], south);
			putGapFloorVertex(buffer, west, height, south);
			putGapFloorVertex(buffer, east, heights[ex][sz], south);
			putGapFloorVertex(buffer, west, heights[sx][ez], north);
		}
		zone.backgroundStart = start;
		zone.backgroundEnd = buffer.getBuffer().position();
	}

	private enum BackgroundTerrain { GAP, LAND, EXCLUDED }

	private BackgroundTerrain backgroundTerrain(Scene scene, Tile[][] tiles, short[][] overlays, int x, int z, int offset,
		RegionManager.Area gapRegion)
	{
		if (x < 0 || x >= tiles.length || z < 0 || z >= tiles[x].length
			|| (gapRegion != null && !gapRegion.shows(areaMapping, x - offset, z - offset, 0)))
		{
			return BackgroundTerrain.EXCLUDED;
		}
		Tile tile = tiles[x][z];
		if (tile == null) return BackgroundTerrain.GAP;
		if (!renderCallbackManager.drawTile(scene, tile)) return BackgroundTerrain.EXCLUDED;

		int overlay = overlays[x][z];
		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint != null && TerrainBlender.isWaterPaint(paint.getTexture(), overlay)) return BackgroundTerrain.EXCLUDED;
		if (paint != null && paint.getNeColor() != HIDDEN_PAINT_COLOR) return BackgroundTerrain.LAND;
		SceneTileModel model = tile.getSceneTileModel();
		if (model != null)
		{
			int[] colors = model.getTriangleColorA();
			int[] textures = model.getTriangleTextureId();
			boolean gap = false;
			for (int face = 0; face < colors.length; face++)
			{
				if (colors[face] == HIDDEN_PAINT_COLOR) gap = true;
				else if (TerrainBlender.isWaterFace(textures == null ? -1 : textures[face], overlay, model.getShape(), face))
				{
					return BackgroundTerrain.EXCLUDED;
				}
			}
			if (!gap) return BackgroundTerrain.LAND;
		}
		return hasUnderwallTunnel(tile) ? BackgroundTerrain.EXCLUDED : BackgroundTerrain.GAP;
	}

	private boolean hasBackgroundSupport(Scene scene, Tile[][] tiles, short[][] overlays, int x, int z, int offset, int dx, int dz,
		RegionManager.Area gapRegion)
	{
		// Look for land within four tiles, while stopping at water,
		// excluded areas, and open voids. This also works across zone boundaries.
		for (int distance = 1; distance <= 4; distance++)
		{
			BackgroundTerrain terrain = backgroundTerrain(scene, tiles, overlays, x + distance * dx, z + distance * dz, offset, gapRegion);
			if (terrain != BackgroundTerrain.GAP) return terrain == BackgroundTerrain.LAND;
		}
		return false;
	}

	private static boolean isFlatBackgroundTile(int[][] heights, int x, int z, int height)
	{
		return heights[x][z] == height && heights[x + 1][z] == height
			&& heights[x][z + 1] == height && heights[x + 1][z + 1] == height;
	}

	private void uploadZoneLevel(Scene scene, Zone zone, int mzx, int mzz, int level, boolean visbelow, Set<Integer> roofIds, GpuIntBuffer vb, GpuIntBuffer ab)
	{
		int ridx = 0;

		// upload the roofs and save their positions
		for (int id : roofIds)
		{
			int pos = vb != null ? vb.getBuffer().position() : 0;

			uploadZoneLevelRoof(scene, zone, mzx, mzz, level, id, visbelow, vb, ab);

			int endpos = vb != null ? vb.getBuffer().position() : 0;

			if (endpos > pos)
			{
				if (!visbelow && !(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && config.roofMode() != GraphicsModConfig.RoofMode.OFF && scene.getWorldViewId() == WorldView.TOPLEVEL)
				{
					zone.roofMeshes.add(RoofMesh.fromVertices(id, vb.getBuffer(), pos, endpos));
				}
				zone.rids[level][ridx] = id;
				zone.roofStart[level][ridx] = pos;
				zone.roofEnd[level][ridx] = endpos;
				++ridx;
			}
		}

		// upload everything else
		uploadZoneLevelRoof(scene, zone, mzx, mzz, level, 0, visbelow, vb, ab);
	}

	private void uploadZoneLevelRoof(Scene scene, Zone zone, int mzx, int mzz, int level, int roofId, boolean visbelow, GpuIntBuffer vb, GpuIntBuffer ab)
	{
		byte[][][] settings = scene.getExtendedTileSettings();
		int[][][] roofs = scene.getRoofs();
		Tile[][][] tiles = scene.getExtendedTiles();

		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET >> 3 : 0;
		this.basex = (mzx - offset) << 10;
		this.basez = (mzz - offset) << 10;

		for (int xoff = 0; xoff < 8; ++xoff)
		{
			for (int zoff = 0; zoff < 8; ++zoff)
			{
				int msx = (mzx << 3) + xoff;
				int msz = (mzz << 3) + zoff;

				boolean isbridge = (settings[1][msx][msz] & Constants.TILE_FLAG_BRIDGE) != 0;
				int maplevel = level;
				if (isbridge)
				{
					++maplevel;
				}

				boolean isvisbelow = maplevel <= 3 && (settings[maplevel][msx][msz] & Constants.TILE_FLAG_VIS_BELOW) != 0;
				if (isvisbelow != visbelow)
				{
					continue;
				}

				int rid;
				if (isvisbelow || maplevel == 0)
				{
					rid = 0;
				}
				else
				{
					rid = roofs[maplevel - 1][msx][msz];
				}

				Tile t = tiles[level][msx][msz];
				if (t == null || !showsTile(t, msx, msz)) continue;
				int edgeRid = 0;
				if (rid == 0 && !isvisbelow && maplevel > 0 && !(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && config.roofMode() != GraphicsModConfig.RoofMode.OFF
					&& scene.getWorldViewId() == WorldView.TOPLEVEL)
				{
					edgeRid = roofEdgeGroup(scene, level, msx, msz);
				}
				if (rid == roofId)
				{
					this.rid = rid;
					uploadZoneTile(scene, zone, t, vb, ab, true, edgeRid == 0);
				}
				if (edgeRid > 0 && edgeRid == roofId)
				{
					this.rid = edgeRid;
					uploadZoneTile(scene, zone, t, vb, ab, false, true);
				}
			}
		}
	}

	int roofEdgeGroup(Scene scene, int level, int x, int z)
	{
		Tile[][][] tiles = scene.getExtendedTiles();
		int[][][] roofs = scene.getRoofs();
		byte[][][] settings = scene.getExtendedTileSettings();
		if (level <= 0 || level >= tiles.length || level >= roofs.length || x < 0 || z < 0
			|| x >= tiles[level].length || z >= tiles[level][x].length) return 0;
		int mapLevel = level + ((settings[1][x][z] & Constants.TILE_FLAG_BRIDGE) != 0 ? 1 : 0);
		if (mapLevel <= 0 || mapLevel >= settings.length || mapLevel - 1 >= roofs.length
			|| (settings[mapLevel][x][z] & Constants.TILE_FLAG_VIS_BELOW) != 0
			|| roofs[mapLevel - 1][x][z] != 0) return 0;
		Tile tile = tiles[level][x][z];
		// The inferred group is used for the objects only; ground remains in its original group.
		if (tile == null || tile.getBridge() != null || !hasRoofEdgeObject(tile)) return 0;
		return uniqueAdjacentRoof(roofs[mapLevel - 1], x, z);
	}

	private static boolean hasRoofEdgeObject(Tile tile)
	{
		if (tile.getWallObject() != null || tile.getDecorativeObject() != null || tile.getGroundObject() != null) return true;
		for (GameObject object : tile.getGameObjects())
		{
			if (object != null && object.getSceneMinLocation().equals(tile.getSceneLocation())) return true;
		}
		return false;
	}

	// Prefer the nearest marked roof within three tiles. If two groups are
	// equally close, leave the object unassigned rather than guessing.
	static int uniqueAdjacentRoof(int[][] roofs, int x, int z)
	{
		int group = 0;
		int bestDistance = Integer.MAX_VALUE;
		boolean ambiguous = false;
		for (int nx = Math.max(0, x - 3); nx < roofs.length && nx <= x + 3; nx++)
		{
			for (int nz = Math.max(0, z - 3); nz < roofs[nx].length && nz <= z + 3; nz++)
			{
				int neighbor = roofs[nx][nz];
				if (neighbor <= 0) continue;
				int dx = nx - x, dz = nz - z;
				int distance = dx * dx + dz * dz;
				if (distance > 9) continue;
				if (distance < bestDistance)
				{
					bestDistance = distance;
					group = neighbor;
					ambiguous = false;
				}
				else if (distance == bestDistance && group != neighbor)
				{
					ambiguous = true;
				}
			}
		}
		return ambiguous ? 0 : group;
	}

	private void zoneSize(Zone z, Tile t)
	{
		SceneTilePaint paint = t.getSceneTilePaint();
		if (paint != null)
		{
			z.sizeO += 2;
		}

		SceneTileModel model = t.getSceneTileModel();
		if (model != null)
		{
			z.sizeO += model.getFaceX().length;
		}

		WallObject wallObject = t.getWallObject();
		if (wallObject != null)
		{
			zoneRenderableSize(z, wallObject.getRenderable1());
			zoneRenderableSize(z, wallObject.getRenderable2());
		}

		DecorativeObject decorativeObject = t.getDecorativeObject();
		if (decorativeObject != null)
		{
			zoneRenderableSize(z, decorativeObject.getRenderable());
			zoneRenderableSize(z, decorativeObject.getRenderable2());
		}

		GroundObject groundObject = t.getGroundObject();
		if (groundObject != null)
		{
			zoneRenderableSize(z, groundObject.getRenderable());
		}

		GameObject[] gameObjects = t.getGameObjects();
		for (GameObject gameObject : gameObjects)
		{
			if (gameObject == null)
			{
				continue;
			}

			if (!gameObject.getSceneMinLocation().equals(t.getSceneLocation()))
			{
				continue;
			}

			Renderable renderable = gameObject.getRenderable();
			zoneRenderableSize(z, renderable);
		}

		Tile bridge = t.getBridge();
		if (bridge != null)
		{
			zoneSize(z, bridge);
		}
	}

	private int uploadZoneTile(Scene scene, Zone zone, Tile t, GpuIntBuffer vertexBuffer, GpuIntBuffer ab, boolean includeTerrain, boolean includeObjects)
	{
		int len = 0;
		boolean drawTile = renderCallbackManager.drawTile(scene, t);

		SceneTilePaint paint = t.getSceneTilePaint();
		if (includeTerrain && paint != null && drawTile)
		{
			Point tilePoint = t.getSceneLocation();
			len = upload(scene, paint,
				t.getRenderLevel(), tilePoint.getX(), tilePoint.getY(),
				vertexBuffer,
				tilePoint.getX() * 128 - basex, tilePoint.getY() * 128 - basez
			);
		}

		SceneTileModel model = t.getSceneTileModel();
		if (includeTerrain && model != null && drawTile)
		{
			Point tilePoint = t.getSceneLocation();
			len += upload(scene, model, t.getRenderLevel(), tilePoint.getX(), tilePoint.getY(), vertexBuffer);
		}

		if (!includeObjects) return len;

		int hoverRoof = 0;
		int objectStart = vertexBuffer != null ? vertexBuffer.getBuffer().position() : 0;
		if (rid == 0 && vertexBuffer != null && !(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && config.roofMode() != GraphicsModConfig.RoofMode.OFF
			&& scene.getWorldViewId() == WorldView.TOPLEVEL)
		{
			int plane = t.getRenderLevel();
			Point location = t.getSceneLocation();
			int x = location.getX() + GraphicsModPlugin.SCENE_OFFSET;
			int z = location.getY() + GraphicsModPlugin.SCENE_OFFSET;
			int[][][] roofs = scene.getRoofs();
			if (plane >= 0 && plane < roofs.length && x >= 0 && x < roofs[plane].length
				&& z >= 0 && z < roofs[plane][x].length)
			{
				hoverRoof = roofs[plane][x][z];
				if (hoverRoof == 0 && t.getWallObject() != null) hoverRoof = uniqueAdjacentRoof(roofs[plane], x, z);
			}
		}

		WallObject wallObject = t.getWallObject();
		if (wallObject != null && renderCallbackManager.drawObject(scene, wallObject))
		{
			Renderable renderable1 = wallObject.getRenderable1();
			uploadZoneRenderable(renderable1, zone, 0, wallObject.getX(), wallObject.getZ(), wallObject.getY(), -1, -1, -1, -1, wallObject.getId(), vertexBuffer, ab, AoObjectType.WALL);

			Renderable renderable2 = wallObject.getRenderable2();
			uploadZoneRenderable(renderable2, zone, 0, wallObject.getX(), wallObject.getZ(), wallObject.getY(), -1, -1, -1, -1, wallObject.getId(), vertexBuffer, ab, AoObjectType.WALL);
		}

		DecorativeObject decorativeObject = t.getDecorativeObject();
		if (decorativeObject != null && renderCallbackManager.drawObject(scene, decorativeObject))
		{
			Renderable renderable = decorativeObject.getRenderable();
			uploadZoneRenderable(renderable, zone, 0, decorativeObject.getX() + decorativeObject.getXOffset(), decorativeObject.getZ(), decorativeObject.getY() + decorativeObject.getYOffset(), -1, -1, -1, -1, decorativeObject.getId(), vertexBuffer, ab, AoObjectType.DECORATION);

			Renderable renderable2 = decorativeObject.getRenderable2();
			uploadZoneRenderable(renderable2, zone, 0, decorativeObject.getX() + decorativeObject.getXOffset2(), decorativeObject.getZ(), decorativeObject.getY() + decorativeObject.getYOffset2(), -1, -1, -1, -1, decorativeObject.getId(), vertexBuffer, ab, AoObjectType.DECORATION);
		}

		GroundObject groundObject = t.getGroundObject();
		if (groundObject != null && renderCallbackManager.drawObject(scene, groundObject))
		{
			Renderable renderable = groundObject.getRenderable();
			uploadZoneRenderable(renderable, zone, 0, groundObject.getX(), groundObject.getZ(), groundObject.getY(),
				-1, -1, -1, -1,
				groundObject.getId(),
				vertexBuffer, ab, AoObjectType.GROUND_DECORATION);
		}

		GameObject[] gameObjects = t.getGameObjects();
		for (GameObject gameObject : gameObjects)
		{
			if (gameObject == null)
			{
				continue;
			}

			Point min = gameObject.getSceneMinLocation(), max = gameObject.getSceneMaxLocation();

			if (!min.equals(t.getSceneLocation()))
			{
				continue;
			}

			if (!renderCallbackManager.drawObject(scene, gameObject))
			{
				continue;
			}

			Renderable renderable = gameObject.getRenderable();
			uploadZoneRenderable(renderable, zone, gameObject.getModelOrientation(), gameObject.getX(), gameObject.getZ(), gameObject.getY(),
				min.getX(), min.getY(), max.getX(), max.getY(),
				gameObject.getId(),
				vertexBuffer, ab, AoObjectType.GAME_OBJECT);
		}

		if (hoverRoof > 0 && vertexBuffer.getBuffer().position() > objectStart)
		{
			zone.hoverMeshes.add(RoofMesh.fromVertices(hoverRoof, vertexBuffer.getBuffer(), objectStart, vertexBuffer.getBuffer().position()));
		}

		Tile bridge = t.getBridge();
		if (bridge != null)
		{
			len += uploadZoneTile(scene, zone, bridge, vertexBuffer, ab, includeTerrain, includeObjects);
		}

		return len;
	}

	private void zoneRenderableSize(Zone z, Renderable r)
	{
		Model m = null;
		if (r instanceof Model)
		{
			m = (Model) r;
		}
		else if (r instanceof DynamicObject)
		{
			m = ((DynamicObject) r).getModelZbuf();
		}
		if (m == null)
		{
			return;
		}

		byte[] transparencies = m.getFaceTransparencies();
		int faceCount = m.getFaceCount();
		if (transparencies != null)
		{
			for (int face = 0; face < faceCount; ++face)
			{
				boolean alpha = transparencies[face] != 0;
				if (alpha)
				{
					z.sizeA++;
				}
				else
				{
					z.sizeO++;
				}
			}
			return;
		}
		z.sizeO += faceCount;
	}

	private void uploadZoneRenderable(Renderable r, Zone zone, int orient, int x, int y, int z, int lx, int lz, int ux, int uz, int id, GpuIntBuffer vb, GpuIntBuffer ab, int aoType)
	{
		int pos = ab != null ? ab.getBuffer().position() : 0;
		if (AoObjectType.isLavaFlow(id, r)) aoType = AoObjectType.LAVA_FLOW;
		aoType = AoObjectType.withoutWaterline(id, aoType);
		Model model = null;
		if (r instanceof Model)
		{
			model = (Model) r;
			uploadStaticModel(model, orient, x - basex, y, z - basez, vb, ab, aoType);
		}
		else if (r instanceof DynamicObject)
		{
			model = ((DynamicObject) r).getModelZbuf();
			if (model != null)
			{
				uploadStaticModel(model, orient, x - basex, y, z - basez, vb, ab, aoType);
			}
		}
		int endpos = ab != null ? ab.getBuffer().position() : 0;
		if (endpos > pos)
		{
			assert model != null;
			if (lx > -1)
			{
				lx -= basex >> 7;
				lz -= basez >> 7;
				ux -= basex >> 7;
				uz -= basez >> 7;
				assert lx >= 0 : lx;
				assert lz >= 0 : lz;
				assert ux < 25 : ux; // largest object?
				assert uz < 25 : uz;
			}
			zone.addAlphaModel(model, pos, endpos,
				x - basex, y, z - basez,
				lx, lz, ux, uz,
				rid, level, id);
		}
	}

	private static final int HIDDEN_PAINT_COLOR = 12345678;

	private static boolean isUnderwallTunnel(TileObject object)
	{
		if (object == null) return false;
		int id = object.getId();
		return id == ObjectID.VARROCK_SC_TUNNEL_WEST || id == ObjectID.VARROCK_SC_TUNNEL_EAST;
	}

	private static boolean hasUnderwallTunnel(Tile tile)
	{
		if (isUnderwallTunnel(tile.getWallObject()) || isUnderwallTunnel(tile.getDecorativeObject()) || isUnderwallTunnel(tile.getGroundObject()))
		{
			return true;
		}
		for (GameObject object : tile.getGameObjects())
		{
			if (isUnderwallTunnel(object)) return true;
		}
		return false;
	}


	private int upload(Scene scene, SceneTilePaint tile, int tileZ, int tileX, int tileY, GpuIntBuffer vertexBuffer, int lx, int lz)
	{
		tileX += scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
		tileY += scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;

		final int[][][] tileHeights = scene.getTileHeights();
		final int swHeight = tileHeights[tileZ][tileX][tileY];
		final int seHeight = tileHeights[tileZ][tileX + 1][tileY];
		final int neHeight = tileHeights[tileZ][tileX + 1][tileY + 1];
		final int nwHeight = tileHeights[tileZ][tileX][tileY + 1];

		final int swColor = tile.getSwColor();
		final int seColor = tile.getSeColor();
		final int neColor = tile.getNeColor();
		final int nwColor = tile.getNwColor();

		if (neColor == HIDDEN_PAINT_COLOR)
		{
			return 0;
		}

		// 0,0
		final int lx0 = lx;
		final int ly0 = swHeight;
		final int lz0 = lz;

		// 1,0
		final int lx1 = lx + Perspective.LOCAL_TILE_SIZE;
		final int ly1 = seHeight;
		final int lz1 = lz;

		// 1,1
		final int lx2 = lx + Perspective.LOCAL_TILE_SIZE;
		final int ly2 = neHeight;
		final int lz2 = lz + Perspective.LOCAL_TILE_SIZE;

		// 0,1
		final int lx3 = lx;
		final int ly3 = nwHeight;
		final int lz3 = lz + Perspective.LOCAL_TILE_SIZE;

		int tex = tile.getTexture() + 1;
		boolean water = !(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && TerrainBlender.isWaterPaint(tex - 1, scene.getOverlayIds()[tileZ][tileX][tileY]);
		int swBlend = TerrainBlender.NO_BLEND;
		int seBlend = TerrainBlender.NO_BLEND;
		int neBlend = TerrainBlender.NO_BLEND;
		int nwBlend = TerrainBlender.NO_BLEND;
		if (!(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && scene.getWorldViewId() == WorldView.TOPLEVEL && (tex > 0 || !water))
		{
			swBlend = terrainBlender.sharedColor(scene, tileZ, tileX, tileY, 0, water);
			seBlend = terrainBlender.sharedColor(scene, tileZ, tileX, tileY, 2, water);
			neBlend = terrainBlender.sharedColor(scene, tileZ, tileX, tileY, 3, water);
			nwBlend = terrainBlender.sharedColor(scene, tileZ, tileX, tileY, 1, water);
		}

		int size = Perspective.LOCAL_TILE_SIZE;
		boolean lava = !(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && (tex == 32 || tex == 57);
		if (lava) lavaTiles.set(ShorelineDistance.zoneTileIndex(tileZ, tileX, tileY));
		int paintFlag = water ? WATER_PAINT_FLAG : 0;
		int swWater = waterData(scene, tileZ, tileX, tileY, 0, 0, ly0, water) | paintFlag;
		int seWater = waterData(scene, tileZ, tileX, tileY, size, 0, ly1, water) | paintFlag;
		int neWater = waterData(scene, tileZ, tileX, tileY, size, size, ly2, water) | paintFlag;
		int nwWater = waterData(scene, tileZ, tileX, tileY, 0, size, ly3, water) | paintFlag;
		int edgeCurves = water ? shorelineEdgeCurves(scene, tileZ, tileX, tileY,
			ly0, ly1, ly2, ly3, swWater, seWater, neWater, nwWater) : 0;
		// Painted water UVs are binary at the corners. Pack the bilinear terms above
		// those bits so both triangles can reconstruct the same shoreline field.
		int shorelineU = ((swWater & 1023) + (neWater & 1023) - (seWater & 1023) - (nwWater & 1023)) << 2;
		int east = water ? shorelineU | 1 : 256;
		int south = water ? (tileZ << 13) | (edgeCurves << 1) : lava ? tileZ << 13 : 0;
		int north = water ? south | 1 : south | 256;
		int upperTriangle = water ? 2 : 0;
		if (water)
		{
			shorelineWaterTiles.set(ShorelineDistance.zoneTileIndex(tileZ, tileX, tileY));
			addWaterRange(vertexBuffer, 6);
		}
		putTerrainVertex(vertexBuffer, lx2, ly2, lz2, neColor, tex, east | upperTriangle, north, neBlend, neWater);
		putTerrainVertex(vertexBuffer, lx3, ly3, lz3, nwColor, tex, shorelineU | upperTriangle, north, nwBlend, nwWater);
		putTerrainVertex(vertexBuffer, lx1, ly1, lz1, seColor, tex, east | upperTriangle, south, seBlend, seWater);

		putTerrainVertex(vertexBuffer, lx0, ly0, lz0, swColor, tex, shorelineU, south, swBlend, swWater);
		putTerrainVertex(vertexBuffer, lx1, ly1, lz1, seColor, tex, east, south, seBlend, seWater);
		putTerrainVertex(vertexBuffer, lx3, ly3, lz3, nwColor, tex, shorelineU, north, nwBlend, nwWater);

		return 6;
	}

	private int upload(Scene scene, SceneTileModel sceneTileModel, int plane, int tileX, int tileY, GpuIntBuffer vertexBuffer)
	{
		int lx = tileX * Perspective.LOCAL_TILE_SIZE;
		int lz = tileY * Perspective.LOCAL_TILE_SIZE;
		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
		int sceneX = tileX + offset;
		int sceneY = tileY + offset;
		int underlay = 0;
		int overlay = scene.getOverlayIds()[plane][sceneX][sceneY];
		if (scene.getWorldViewId() == WorldView.TOPLEVEL)
		{
			underlay = scene.getUnderlayIds()[plane][sceneX][sceneY];
			for (int corner = 0; corner < modelBlendColors.length; corner++)
			{
				modelBlendColors[corner] = terrainBlender.sharedColor(scene, plane, sceneX, sceneY, corner, false);
			}
		}
		else
		{
			Arrays.fill(modelBlendColors, TerrainBlender.NO_BLEND);
		}
		final int[] faceX = sceneTileModel.getFaceX();
		final int[] faceY = sceneTileModel.getFaceY();
		final int[] faceZ = sceneTileModel.getFaceZ();

		final int[] vertexX = sceneTileModel.getVertexX();
		final int[] vertexY = sceneTileModel.getVertexY();
		final int[] vertexZ = sceneTileModel.getVertexZ();

		final int[] triangleColorA = sceneTileModel.getTriangleColorA();
		final int[] triangleColorB = sceneTileModel.getTriangleColorB();
		final int[] triangleColorC = sceneTileModel.getTriangleColorC();

		final int[] triangleTextures = sceneTileModel.getTriangleTextureId();

		final int faceCount = faceX.length;

		int cnt = 0;
		for (int i = 0; i < faceCount; ++i)
		{
			final int vertex0 = faceX[i];
			final int vertex1 = faceY[i];
			final int vertex2 = faceZ[i];

			final int hsl0 = triangleColorA[i];
			final int hsl1 = triangleColorB[i];
			final int hsl2 = triangleColorC[i];

			if (hsl0 == 12345678)
			{
				continue;
			}

			cnt += 3;

			// vertexes are stored in scene local, convert to tile local
			int lx0 = vertexX[vertex0] - basex;
			int ly0 = vertexY[vertex0];
			int lz0 = vertexZ[vertex0] - basez;

			int lx1 = vertexX[vertex1] - basex;
			int ly1 = vertexY[vertex1];
			int lz1 = vertexZ[vertex1] - basez;

			int lx2 = vertexX[vertex2] - basex;
			int ly2 = vertexY[vertex2];
			int lz2 = vertexZ[vertex2] - basez;

			int tex = triangleTextures != null ? triangleTextures[i] + 1 : 0;
			boolean water = !(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && TerrainBlender.isWaterFace(tex - 1, overlay, sceneTileModel.getShape(), i);
			if (!(BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode()) && (tex == 32 || tex == 57)) lavaTiles.set(ShorelineDistance.zoneTileIndex(plane, sceneX, sceneY));
			int x0 = vertexX[vertex0] - lx, z0 = vertexZ[vertex0] - lz;
			int x1 = vertexX[vertex1] - lx, z1 = vertexZ[vertex1] - lz;
			int x2 = vertexX[vertex2] - lx, z2 = vertexZ[vertex2] - lz;
			int water0 = waterData(scene, plane, sceneX, sceneY, x0, z0, ly0, water);
			int water1 = waterData(scene, plane, sceneX, sceneY, x1, z1, ly1, water);
			int water2 = waterData(scene, plane, sceneX, sceneY, x2, z2, ly2, water);
			int edgeCurves = 0;
			if (water)
			{
				int d0 = water0 & 1023, d1 = water1 & 1023, d2 = water2 & 1023;
				edgeCurves = triangleEdgeCurve(scene, plane, sceneX, sceneY, x0, z0, ly0, d0, x1, z1, ly1, d1)
					| triangleEdgeCurve(scene, plane, sceneX, sceneY, x1, z1, ly1, d1, x2, z2, ly2, d2) << 3
					| triangleEdgeCurve(scene, plane, sceneX, sceneY, x2, z2, ly2, d2, x0, z0, ly0, d0) << 6;
			}
			if (water)
			{
				shorelineWaterTiles.set(ShorelineDistance.zoneTileIndex(plane, sceneX, sceneY));
				addWaterRange(vertexBuffer, 3);
			}
			int surface = !water
				? TerrainBlender.landFaceSurface(sceneTileModel.getShape(), i, underlay, overlay, hsl0, hsl1, hsl2) : 0;
			putModelTileVertex(scene, plane, sceneX, sceneY, vertexBuffer, lx0, ly0, lz0, x0, z0, hsl0, tex, surface, water0, edgeCurves, 1);
			putModelTileVertex(scene, plane, sceneX, sceneY, vertexBuffer, lx1, ly1, lz1, x1, z1, hsl1, tex, surface, water1, edgeCurves, 2);
			putModelTileVertex(scene, plane, sceneX, sceneY, vertexBuffer, lx2, ly2, lz2, x2, z2, hsl2, tex, surface, water2, edgeCurves, 3);
		}

		return cnt;
	}

	private void addWaterRange(GpuIntBuffer buffer, int vertexCount)
	{
		int start = buffer.getBuffer().position();
		int end = start + vertexCount * (Zone.VERT_SIZE / Integer.BYTES);
		if (waterRangeCount > 0 && waterRanges[waterRangeCount - 1] == start)
		{
			waterRanges[waterRangeCount - 1] = end;
			return;
		}
		if (waterRangeCount == waterRanges.length)
		{
			waterRanges = Arrays.copyOf(waterRanges, waterRanges.length * 2);
		}
		waterRanges[waterRangeCount++] = start;
		waterRanges[waterRangeCount++] = end;
	}

	private int modelBlendColor(int texture, int surface, int x, int y, int color)
	{
		if (texture == 0)
		{
			return surface != 0 ? TerrainBlender.interpolateLandColor(modelBlendColors, x, y, color, surface) : TerrainBlender.NO_BLEND;
		}
		int corner = TerrainBlender.cornerIndex(x, y);
		return corner >= 0 ? modelBlendColors[corner] : TerrainBlender.NO_BLEND;
	}

	private void putModelTileVertex(Scene scene, int plane, int sceneX, int sceneY, GpuIntBuffer buffer,
		int x, int y, int z, int localX, int localY, int color, int texture, int surface, int waterData, int edgeCurves, int faceCorner)
	{
		int blend;
		if (waterData > 0)
		{
			int corner = TerrainBlender.cornerIndex(localX, localY);
			blend = texture > 0 && corner >= 0 && scene.getWorldViewId() == WorldView.TOPLEVEL
				? terrainBlender.sharedColor(scene, plane, sceneX, sceneY, corner, true) : 0;
		}
		else
		{
			blend = modelBlendColor(texture, surface, localX, localY, color);
		}
		int u = localX * 2, v = localY * 2;
		if (texture == 32 || texture == 57) v |= plane << 13;
		if (waterData > 0)
		{
			waterData |= faceCorner << 13;
			u |= (edgeCurves & 63) << 9;
			v |= ((edgeCurves >> 6) << 9) | (plane << 13);
		}
		putTerrainVertex(buffer, x, y, z, color, texture, u, v, blend, waterData);
	}

	private int triangleEdgeCurve(Scene scene, int plane, int x, int z,
		int x0, int z0, int y0, int distance0, int x1, int z1, int y1, int distance1)
	{
		if (distance0 != 8 && distance1 != 8) return 0;
		int midpoint = shorelineDistance.estimate(scene, plane, x, z, (x0 + x1) / 2, (z0 + z1) / 2, (y0 + y1) / 2);
		int correction = midpoint - (distance0 + distance1) / 2;
		return Math.min(7, Math.max(0, (correction + 4) / 9));
	}

	private int shorelineEdgeCurves(Scene scene, int plane, int x, int z, int sw, int se, int ne, int nw,
		int swDistance, int seDistance, int neDistance, int nwDistance)
	{
		int size = Perspective.LOCAL_TILE_SIZE;
		// Use the same edge correction as shaped water so shared edges agree,
		// including corners where only one endpoint touches the shoreline.
		return triangleEdgeCurve(scene, plane, x, z, 0, 0, sw, swDistance & 1023, 0, size, nw, nwDistance & 1023)
			| triangleEdgeCurve(scene, plane, x, z, size, 0, se, seDistance & 1023, size, size, ne, neDistance & 1023) << 3
			| triangleEdgeCurve(scene, plane, x, z, 0, 0, sw, swDistance & 1023, size, 0, se, seDistance & 1023) << 6
			| triangleEdgeCurve(scene, plane, x, z, 0, size, nw, nwDistance & 1023, size, size, ne, neDistance & 1023) << 9;
	}

	private int waterData(Scene scene, int plane, int x, int y, int localX, int localY, int height, boolean water)
	{
		if (!water)
		{
			return 0;
		}
		int overlay = scene.getOverlayIds()[plane][x][y];
		int material = waterColorTag(overlay, x - areaSceneOffset, y - areaSceneOffset, plane);
		int exposure = shorelineDistance.coastalExposure(scene, plane, x, y, localX, localY, height);
		return shorelineDistance.estimate(scene, plane, x, y, localX, localY, height)
			| exposure << 16 | material << WATER_COLOR_SHIFT;
	}

	private int waterColorTag(int overlay, int x, int y, int plane)
	{
		if (TerrainBlender.isSwampWaterOverlay(overlay)) return SWAMP_COLOR;
		if (TerrainBlender.isPondWaterOverlay(overlay)) return POND_COLOR;
		if (TerrainBlender.isBaxtorianFallsWaterOverlay(overlay))
		{
			return inWaterFixArea(BAXTORIAN_FALLS, x, y, plane) ? FALLS_RIVER_COLOR : FALLS_ORIGINAL_COLOR;
		}
		if (!TerrainBlender.isCaveWaterOverlay(overlay) || inWaterFixArea(EARTHBOUND_CAVERN, x, y, plane))
		{
			return 0;
		}
		return overlay == TerrainBlender.CAVE_WATER_OVERLAY ? CAVE_ORIGINAL_COLOR : DARK_CAVE_ORIGINAL_COLOR;
	}

	private boolean inWaterFixArea(RegionManager.Box area, int x, int y, int plane)
	{
		return areaMapping != null && area.contains(areaMapping.x + x, areaMapping.y + y, areaMapping.plane + plane);
	}

	private static int waterRgb(int colorTag)
	{
		switch (colorTag)
		{
			case POND_COLOR: return TerrainBlender.POND_WATER_RGB;
			case SWAMP_COLOR: return TerrainBlender.SWAMP_WATER_RGB;
			case FALLS_RIVER_COLOR: return BAXTORIAN_RIVER_COLOR;
			case FALLS_ORIGINAL_COLOR: return 0x3f6181;
			case CAVE_ORIGINAL_COLOR: return 0x0b4253;
			case DARK_CAVE_ORIGINAL_COLOR: return 0x0a1a22;
			default: return TerrainBlender.BLUE_WATER_RGB;
		}
	}

	private static void putGapFloorVertex(GpuIntBuffer buffer, int x, int y, int z)
	{
		buffer.put22224(x, y, z, 0, 0);
		buffer.put2222(AoObjectType.packTexture(0, AoObjectType.GAP_FLOOR), 0, 0, 0);
	}

	private void putTerrainVertex(GpuIntBuffer buffer, int x, int y, int z, int color, int texture, int u, int v, int blendColor, int waterData)
	{
		int terrainColor;
		if (waterData > 0)
		{
			// Textured water stores its neighboring texture IDs. Untextured water stores RGB.
			int waterMaterial = texture > 0 ? blendColor : waterRgb(waterData >>> WATER_COLOR_SHIFT);
			color = (color & 0xffff) | (waterMaterial & 0xffff0000);
			terrainColor = waterMaterial & 0xffff;
			if (waterBounds == null)
			{
				waterBounds = new int[]{x, y, z, x, y, z};
			}
			else
			{
				waterBounds[0] = Math.min(waterBounds[0], x);
				waterBounds[1] = Math.min(waterBounds[1], y);
				waterBounds[2] = Math.min(waterBounds[2], z);
				waterBounds[3] = Math.max(waterBounds[3], x);
				waterBounds[4] = Math.max(waterBounds[4], y);
				waterBounds[5] = Math.max(waterBounds[5], z);
			}
		}
		else
		{
			terrainColor = texture > 0 || (color > 0 && color <= 0xffff)
				? TerrainBlender.blendForTexture(blendColor, texture) : 0;
		}
		// Material selection is stored with the color. Keep the exposure in the shoreline data.
		int packedWater = (waterData & 0x67ff) | ((waterData >>> 16) & 3) << 11;
		buffer.put22224(x, y, z, color, packedWater);
		buffer.put2222(AoObjectType.packTexture(texture, waterData > 0 ? AoObjectType.WATER : AoObjectType.LAND_RECEIVER), u, v, terrainColor);
	}

	// scene upload
	private int uploadStaticModel(Model model, int orient, int x, int y, int z, GpuIntBuffer vb, GpuIntBuffer ab, int aoType)
	{
		final int vertexCount = model.getVerticesCount();
		final int triangleCount = model.getFaceCount();

		final float[] vertexX = model.getVerticesX();
		final float[] vertexY = model.getVerticesY();
		final float[] vertexZ = model.getVerticesZ();

		final int[] indices1 = model.getFaceIndices1();
		final int[] indices2 = model.getFaceIndices2();
		final int[] indices3 = model.getFaceIndices3();

		final int[] color1s = model.getFaceColors1();
		final int[] color2s = model.getFaceColors2();
		final int[] color3s = model.getFaceColors3();

		final short[] faceTextures = model.getFaceTextures();

		final byte[] transparencies = model.getFaceTransparencies();
		final byte[] bias = model.getFaceBias();

		int orientSin = 0;
		int orientCos = 0;
		if (orient != 0)
		{
			orientSin = Perspective.SINE[orient];
			orientCos = Perspective.COSINE[orient];
		}

		for (int v = 0; v < vertexCount; ++v)
		{
			int vx = (int) vertexX[v];
			int vy = (int) vertexY[v];
			int vz = (int) vertexZ[v];

			if (orient != 0)
			{
				int x0 = vx;
				vx = vz * orientSin + x0 * orientCos >> 16;
				vz = vz * orientCos - x0 * orientSin >> 16;
			}

			vx += x;
			vy += y;
			vz += z;

			modelLocalXI[v] = vx;
			modelLocalYI[v] = vy;
			modelLocalZI[v] = vz;
		}

		int len = 0;
		for (int face = 0; face < triangleCount; ++face)
		{
			int color1 = color1s[face];
			int color2 = color2s[face];
			int color3 = color3s[face];

			boolean alpha = (transparencies != null && transparencies[face] != 0);

			if (color3 == -1)
			{
				color2 = color3 = color1;
			}
			else if (color3 == -2)
			{
				continue;
			}

			int triangleA = indices1[face];
			int triangleB = indices2[face];
			int triangleC = indices3[face];

			int vx1 = modelLocalXI[triangleA];
			int vy1 = modelLocalYI[triangleA];
			int vz1 = modelLocalZI[triangleA];

			int vx2 = modelLocalXI[triangleB];
			int vy2 = modelLocalYI[triangleB];
			int vz2 = modelLocalZI[triangleB];

			int vx3 = modelLocalXI[triangleC];
			int vy3 = modelLocalYI[triangleC];
			int vz3 = modelLocalZI[triangleC];

			ModelUploader.computeFaceUvs(model, face, 0f, 0f, 0f, false, u, v);

			int su0 = (int) (u[0] * 256f);
			int sv0 = (int) (v[0] * 256f);

			int su1 = (int) (u[1] * 256f);
			int sv1 = (int) (v[1] * 256f);

			int su2 = (int) (u[2] * 256f);
			int sv2 = (int) (v[2] * 256f);

			int alphaBias = 0;
			alphaBias |= transparencies != null ? (transparencies[face] & 0xff) << 24 : 0;
			alphaBias |= bias != null ? (bias[face] & 0xff) << 16 : 0;
			int texture = AoObjectType.packTexture(faceTextures != null ? faceTextures[face] + 1 : 0, aoType);
			GpuIntBuffer buf = alpha ? ab : vb;

			buf.put22224(vx1, vy1, vz1, alphaBias | color1);
			buf.put2222(texture, su0, sv0, 0);

			buf.put22224(vx2, vy2, vz2, alphaBias | color2);
			buf.put2222(texture, su1, sv1, 0);

			buf.put22224(vx3, vy3, vz3, alphaBias | color3);
			buf.put2222(texture, su2, sv2, 0);

			len += 3;
		}

		return len;
	}
}
