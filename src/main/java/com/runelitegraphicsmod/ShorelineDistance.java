package com.runelitegraphicsmod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Perspective;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;

@Slf4j
final class ShorelineDistance
{
	private static final int TILE = Perspective.LOCAL_TILE_SIZE;
	private static final int SEARCH_TILES = 2;
	// The packed vertex distance has 10 bits, including the water marker.
	private static final int COASTAL_EXPOSURE_SEARCH_TILES = 7;
	private static final int[] WAVE_PROBE_X = {5, 4, 0, -4, -5, -4, 0, 4};
	private static final int[] WAVE_PROBE_Z = {0, 4, 5, 4, 0, -4, -5, -4};
	private static final int ZONE_TILES = 8;
	private static final int ZONE_TILE_COUNT = ZONE_TILES * ZONE_TILES;
	private static final int HEADER_FLOATS = 4 * ZONE_TILE_COUNT * 4;
	private static final int WATER_MARKER = 8;
	private static final int UNDRAWN_COLOR = 12345678;
	private static final int EDGE_SAMPLE_SPACING = 16;
	private static final int DIAGNOSTIC_RADIUS = 12;
	private static final int[] BANK_PROBES = {2, 10, 26, 52, 96, TILE, 160, 192, 224, 2 * TILE};

	private final Map<Integer, List<Segment>> edgesByTile = new HashMap<>();
	private final boolean lava;

	ShorelineDistance() { this(false); }
	ShorelineDistance(boolean lava) { this.lava = lava; }

	private boolean isFluidFace(int texture, int overlay, int shape, int face)
	{
		return lava ? texture == 31 || texture == 56 : TerrainBlender.isWaterFace(texture, overlay, shape, face);
	}


	void startZone()
	{
		edgesByTile.clear();
	}

	static int zoneTileIndex(int plane, int x, int z)
	{
		return plane * ZONE_TILE_COUNT + (x & 7) * ZONE_TILES + (z & 7);
	}

	float[] packZone(Scene scene, int zoneX, int zoneZ, BitSet waterTiles)
	{
		if (waterTiles.isEmpty())
		{
			return null;
		}
		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
		int tileX = zoneX * ZONE_TILES, tileZ = zoneZ * ZONE_TILES;
		int baseX = (tileX - offset) * TILE, baseZ = (tileZ - offset) * TILE;
		// Water stores one extra texel per tile with the four bank color samples.
		int headerSize = lava ? HEADER_FLOATS : 2 * HEADER_FLOATS;
		float[] data = new float[headerSize];
		int pos = headerSize;
		int[][] bankCorners = lava ? null : new int[4][(ZONE_TILES + 1) * (ZONE_TILES + 1)];
		for (int index = waterTiles.nextSetBit(0); index >= 0; index = waterTiles.nextSetBit(index + 1))
		{
			int plane = index / ZONE_TILE_COUNT;
			int x = tileX + index / ZONE_TILES % ZONE_TILES, z = tileZ + index % ZONE_TILES;
			Tile[][] tiles = scene.getExtendedTiles()[plane];
			int[][] heights = scene.getTileHeights()[plane];
			short[][] overlays = scene.getOverlayIds()[plane];
			if (bankCorners != null)
			{
				int sides = straightBankSides(tiles, heights, overlays, plane, x, z, offset);
				data[index * 4 + 2] = sides;
				if (sides != 0)
				{
					data[index * 4 + 3] = straightBankTransitions(tiles, heights, overlays, plane, x, z, offset, sides);
				}
				int colorIndex = HEADER_FLOATS + index * 4;
				data[colorIndex] = bankCorner(tiles, overlays, bankCorners[plane], tileX, tileZ, x, z);
				data[colorIndex + 1] = bankCorner(tiles, overlays, bankCorners[plane], tileX, tileZ, x + 1, z);
				data[colorIndex + 2] = bankCorner(tiles, overlays, bankCorners[plane], tileX, tileZ, x, z + 1);
				data[colorIndex + 3] = bankCorner(tiles, overlays, bankCorners[plane], tileX, tileZ, x + 1, z + 1);
			}
			int start = pos;
			for (int tx = Math.max(0, x - SEARCH_TILES); tx <= Math.min(tiles.length - 1, x + SEARCH_TILES); tx++)
			{
				for (int tz = Math.max(0, z - SEARCH_TILES); tz <= Math.min(tiles[tx].length - 1, z + SEARCH_TILES); tz++)
				{
					for (Segment edge : waterEdges(tiles, heights, overlays, plane, tx, tz, offset))
					{
						if (pos + 8 > data.length)
						{
							data = Arrays.copyOf(data, data.length * 2);
						}
						data[pos] = (float) (edge.x - baseX);
						data[pos + 1] = (float) edge.y;
						data[pos + 2] = (float) (edge.z - baseZ);
						data[pos + 4] = (float) (edge.x + edge.dx - baseX);
						data[pos + 5] = (float) (edge.y + edge.dy);
						data[pos + 6] = (float) (edge.z + edge.dz - baseZ);
						pos += 8;
					}
				}
			}
			data[index * 4] = start / 4;
			data[index * 4 + 1] = pos / 4;
		}
		return lava && pos == headerSize ? null : Arrays.copyOf(data, pos);
	}

	private int straightBankTransitions(Tile[][] tiles, int[][] heights, short[][] overlays,
		int plane, int x, int z, int offset, int sides)
	{
		int transitions = 0;
		int northSouth = sides & 12;
		int eastWest = sides & 3;
		// At an open tile side, only the banks running across that side can
		// continue into the next tile. Fade if those banks don't agree there.
		if ((sides & 1) == 0 && (straightBankSides(tiles, heights, overlays, plane, x - 1, z, offset) & 12) != northSouth)
		{
			transitions |= 1;
		}
		if ((sides & 2) == 0 && (straightBankSides(tiles, heights, overlays, plane, x + 1, z, offset) & 12) != northSouth)
		{
			transitions |= 2;
		}
		if ((sides & 4) == 0 && (straightBankSides(tiles, heights, overlays, plane, x, z - 1, offset) & 3) != eastWest)
		{
			transitions |= 4;
		}
		if ((sides & 8) == 0 && (straightBankSides(tiles, heights, overlays, plane, x, z + 1, offset) & 3) != eastWest)
		{
			transitions |= 8;
		}
		return transitions;
	}

	private int straightBankSides(Tile[][] tiles, int[][] heights, short[][] overlays, int plane, int x, int z, int offset)
	{
		if (x < 0 || x >= tiles.length || z < 0 || z >= tiles[x].length) return 0;
		int tileX = (x - offset) * TILE, tileZ = (z - offset) * TILE;
		int sides = 0;
		for (Segment edge : waterEdges(tiles, heights, overlays, plane, x, z, offset))
		{
			if (edge.dx == 0 && Math.abs(edge.dz) == TILE && Math.min(edge.z, edge.z + edge.dz) == tileZ)
			{
				if (edge.x == tileX) sides |= 1;
				else if (edge.x == tileX + TILE) sides |= 2;
				else return 0;
			}
			else if (edge.dz == 0 && Math.abs(edge.dx) == TILE && Math.min(edge.x, edge.x + edge.dx) == tileX)
			{
				if (edge.z == tileZ) sides |= 4;
				else if (edge.z == tileZ + TILE) sides |= 8;
				else return 0;
			}
			else return 0;
		}
		// A straight run uses the same distance field as the corner it meets.
		return sides;
	}

	private static int bankCorner(Tile[][] tiles, short[][] overlays, int[] corners, int baseX, int baseZ, int x, int z)
	{
		int index = (x - baseX) * (ZONE_TILES + 1) + z - baseZ;
		if (corners[index] != 0) return corners[index];
		int best = -1;
		int nearest = Integer.MAX_VALUE;
		for (int tx = Math.max(0, x - 2); tx < Math.min(tiles.length, x + 2); tx++)
		{
			for (int tz = Math.max(0, z - 2); tz < Math.min(tiles[tx].length, z + 2); tz++)
			{
				int dx = 2 * (tx - x) + 1;
				int dz = 2 * (tz - z) + 1;
				int distance = dx * dx + dz * dz;
				if (distance >= nearest) continue;
				int color = bankTileColor(tiles[tx][tz], overlays[tx][tz]);
				if (color < 0) continue;
				best = color;
				nearest = distance;
			}
		}
		// Zero marks an uncached corner, one marks a corner with no land sample.
		return corners[index] = best + 2;
	}

	private static int bankTileColor(Tile tile, int overlay)
	{
		if (tile == null) return -1;
		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint != null && !TerrainBlender.isWaterPaint(paint.getTexture(), overlay))
		{
			int color = paint.getNeColor();
			if (color >= 0 && color <= 0xffff) return bankMaterial(paint.getTexture(), color);
		}
		SceneTileModel model = tile.getSceneTileModel();
		if (model == null) return -1;
		int[] colors = model.getTriangleColorA();
		int[] textures = model.getTriangleTextureId();
		for (int face = 0; face < colors.length; face++)
		{
			int texture = textures == null ? -1 : textures[face];
			if (colors[face] >= 0 && colors[face] <= 0xffff
				&& !TerrainBlender.isWaterFace(texture, overlay, model.getShape(), face))
			{
				return bankMaterial(texture, colors[face]);
			}
		}
		return -1;
	}

	private static int bankMaterial(int texture, int color)
	{
		// Textured faces only carry lighting in the color field. For untextured
		// faces keep hue and saturation, without the baked terrain lightness.
		return texture >= 0 ? (texture + 1) << 16 : color & 0xff80;
	}

	void logNearby(Scene scene, int plane, int sceneX, int sceneZ)
	{
		Tile[][] tiles = scene.getExtendedTiles()[plane];
		int[][] heights = scene.getTileHeights()[plane];
		short[][] overlays = scene.getOverlayIds()[plane];
		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
		int centerX = sceneX + offset, centerZ = sceneZ + offset;
		int count = 0;
		log.debug("Shoreline diagnostic start: playerWorld=({}, {}, {}) radius={}", scene.getBaseX() + sceneX, scene.getBaseY() + sceneZ, plane, DIAGNOSTIC_RADIUS);
		for (int x = Math.max(0, centerX - DIAGNOSTIC_RADIUS); x <= Math.min(tiles.length - 1, centerX + DIAGNOSTIC_RADIUS); x++)
		{
			for (int z = Math.max(0, centerZ - DIAGNOSTIC_RADIUS); z <= Math.min(tiles[x].length - 1, centerZ + DIAGNOSTIC_RADIUS); z++)
			{
				Tile tile = tileAt(tiles, plane, x, z);
				if (tile == null) continue;
				int overlay = overlays[x][z];
				SceneTilePaint paint = tile.getSceneTilePaint();
				SceneTileModel model = tile.getSceneTileModel();
				if (isPaintedWater(paint, overlay))
				{
					int lx = (x - offset) * TILE, lz = (z - offset) * TILE;
					Vertex sw = new Vertex(lx, heights[x][z], lz);
					Vertex se = new Vertex(lx + TILE, heights[x + 1][z], lz);
					Vertex ne = new Vertex(lx + TILE, heights[x + 1][z + 1], lz + TILE);
					Vertex nw = new Vertex(lx, heights[x][z + 1], lz + TILE);
					log.debug("Shoreline diagnostic tile=({}, {}, {}) paint texture={} overlay={} detectedEdges={} cornerDistances=[{},{},{},{}] probes=[{}; {}; {}; {}]",
						scene.getBaseX() + x - offset, scene.getBaseY() + z - offset, plane, paint.getTexture(), overlay,
						findWaterEdges(tiles, heights, overlays, plane, x, z, offset).size(),
						estimate(scene, plane, x, z, 0, 0, sw.y) - WATER_MARKER,
						estimate(scene, plane, x, z, TILE, 0, se.y) - WATER_MARKER,
						estimate(scene, plane, x, z, TILE, TILE, ne.y) - WATER_MARKER,
						estimate(scene, plane, x, z, 0, TILE, nw.y) - WATER_MARKER,
						describeEdge(tiles, heights, overlays, plane, offset, sw, se, 1),
						describeEdge(tiles, heights, overlays, plane, offset, se, ne, 1),
						describeEdge(tiles, heights, overlays, plane, offset, ne, nw, 1),
						describeEdge(tiles, heights, overlays, plane, offset, nw, sw, 1));
					count++;
				}
				if (model == null) continue;
				int[] a = model.getFaceX(), b = model.getFaceY(), c = model.getFaceZ();
				int[] textures = model.getTriangleTextureId(), colors = model.getTriangleColorA();
				for (int i = 0; i < a.length; i++)
				{
					int texture = textures == null ? -1 : textures[i];
					if (colors[i] == UNDRAWN_COLOR || !isFluidFace(texture, overlay, model.getShape(), i)) continue;
					Vertex v0 = vertex(model, a[i]), v1 = vertex(model, b[i]), v2 = vertex(model, c[i]);
					int winding = Integer.signum(side(v0.x, v0.z, v1.x, v1.z, v2.x, v2.z));
					if (winding == 0) continue;
					int lx = (x - offset) * TILE, lz = (z - offset) * TILE;
					log.debug("Shoreline diagnostic tile=({}, {}, {}) shape={} face={} texture={} overlay={} vertices=[{},{},{};{},{},{};{},{},{}] distances=[{},{},{}] midDistances=[{},{},{}] probes=[{}; {}; {}]",
						scene.getBaseX() + x - offset, scene.getBaseY() + z - offset, plane, model.getShape(), i, texture, overlay,
						v0.x, v0.y, v0.z, v1.x, v1.y, v1.z, v2.x, v2.y, v2.z,
						estimate(scene, plane, x, z, v0.x - lx, v0.z - lz, v0.y) - WATER_MARKER,
						estimate(scene, plane, x, z, v1.x - lx, v1.z - lz, v1.y) - WATER_MARKER,
						estimate(scene, plane, x, z, v2.x - lx, v2.z - lz, v2.y) - WATER_MARKER,
						estimate(scene, plane, x, z, (v0.x + v1.x) / 2 - lx, (v0.z + v1.z) / 2 - lz, (v0.y + v1.y) / 2) - WATER_MARKER,
						estimate(scene, plane, x, z, (v1.x + v2.x) / 2 - lx, (v1.z + v2.z) / 2 - lz, (v1.y + v2.y) / 2) - WATER_MARKER,
						estimate(scene, plane, x, z, (v2.x + v0.x) / 2 - lx, (v2.z + v0.z) / 2 - lz, (v2.y + v0.y) / 2) - WATER_MARKER,
						describeEdge(tiles, heights, overlays, plane, offset, v0, v1, winding),
						describeEdge(tiles, heights, overlays, plane, offset, v1, v2, winding),
						describeEdge(tiles, heights, overlays, plane, offset, v2, v0, winding));
					count++;
				}
			}
		}
		log.debug("Shoreline diagnostic end: {} water tiles or faces", count);
	}

	private String describeEdge(Tile[][] tiles, int[][] heights, short[][] overlays, int plane, int offset,
		Vertex a, Vertex b, int winding)
	{
		double dx = b.x - a.x, dz = b.z - a.z;
		double length = Math.hypot(dx, dz);
		if (length == 0) return "degenerate";
		double x = (a.x + b.x) * 0.5, z = (a.z + b.z) * 0.5, y = (a.y + b.y) * 0.5;
		StringBuilder result = new StringBuilder();
		result.append('(').append(a.x).append(',').append(a.z).append(")->(").append(b.x).append(',').append(b.z).append(") y=").append(y);
		for (int probe : BANK_PROBES)
		{
			double px = x + winding * dz * probe / length;
			double pz = z - winding * dx * probe / length;
			Surface surface = surfaceAt(tiles, heights, overlays, plane, offset, px, pz, y);
			result.append(' ').append(probe).append('=').append(surface);
			if (surface == Surface.EMPTY && (probe == 2 || probe == 52 || probe == 128))
			{
				int tx = (int) Math.floor(px / TILE) + offset, tz = (int) Math.floor(pz / TILE) + offset;
				Tile tile = tileAt(tiles, plane, tx, tz);
				if (tile == null)
				{
					result.append("(no-visible-tile)");
				}
				else
				{
					SceneTilePaint paint = tile.getSceneTilePaint();
					SceneTileModel model = tile.getSceneTileModel();
					result.append("(overlay:").append(overlays[tx][tz]);
					result.append(",paint:").append(paint == null ? "none" : paint.getTexture());
					result.append(",shape:").append(model == null ? "none" : model.getShape());
					result.append(",heights:").append(heights[tx][tz]).append('/').append(heights[tx + 1][tz])
						.append('/').append(heights[tx + 1][tz + 1]).append('/').append(heights[tx][tz + 1]).append(')');
				}
			}
		}
		return result.toString();
	}

	int estimate(Scene scene, int plane, int x, int z, int localX, int localZ, int waterY)
	{
		Tile[][] tiles = scene.getExtendedTiles()[plane];
		int[][] heights = scene.getTileHeights()[plane];
		short[][] overlays = scene.getOverlayIds()[plane];
		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
		int vertexX = (x - offset) * TILE + localX;
		int vertexZ = (z - offset) * TILE + localZ;
		double nearest = (COASTAL_EXPOSURE_SEARCH_TILES * TILE) * (COASTAL_EXPOSURE_SEARCH_TILES * TILE);
		for (int tx = Math.max(0, x - COASTAL_EXPOSURE_SEARCH_TILES); tx <= Math.min(tiles.length - 1, x + COASTAL_EXPOSURE_SEARCH_TILES); tx++)
		{
			for (int tz = Math.max(0, z - COASTAL_EXPOSURE_SEARCH_TILES); tz <= Math.min(tiles[tx].length - 1, z + COASTAL_EXPOSURE_SEARCH_TILES); tz++)
			{
				int dx = distanceToTile(vertexX - (tx - offset) * TILE);
				int dz = distanceToTile(vertexZ - (tz - offset) * TILE);
				if (dx * dx + dz * dz >= nearest)
				{
					continue;
				}
				for (Segment edge : waterEdges(tiles, heights, overlays, plane, tx, tz, offset))
				{
					nearest = Math.min(nearest, edge.distanceSquared(vertexX, vertexZ, waterY));
				}
			}
		}
		return WATER_MARKER + (int) Math.round(Math.sqrt(nearest));
	}

	int coastalExposure(Scene scene, int plane, int x, int z, int localX, int localZ, int waterY)
	{
		Tile[][] tiles = scene.getExtendedTiles()[plane];
		int[][] heights = scene.getTileHeights()[plane];
		short[][] overlays = scene.getOverlayIds()[plane];
		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET : 0;
		double originX = (x - offset) * TILE + localX, originZ = (z - offset) * TILE + localZ;
		int open = 0;
		for (int i = 0; i < WAVE_PROBE_X.length; i++)
		{
			double dx = WAVE_PROBE_X[i] * TILE, dz = WAVE_PROBE_Z[i] * TILE;
			if (surfaceAt(tiles, heights, overlays, plane, offset, originX + dx, originZ + dz, waterY) == Surface.WATER
				&& surfaceAt(tiles, heights, overlays, plane, offset, originX + dx * 0.25, originZ + dz * 0.25, waterY) == Surface.WATER
				&& surfaceAt(tiles, heights, overlays, plane, offset, originX + dx * 0.5, originZ + dz * 0.5, waterY) == Surface.WATER
				&& surfaceAt(tiles, heights, overlays, plane, offset, originX + dx * 0.75, originZ + dz * 0.75, waterY) == Surface.WATER)
			{
				open |= 1 << i;
			}
		}
		// A small opening admits weaker waves than a broad stretch of open water.
		int wrapped = open | open << 8;
		int pairs = wrapped & (wrapped >> 1);
		int triples = pairs & (pairs >> 1);
		int fours = triples & (triples >> 1);
		int fives = fours & (fours >> 1);
		if ((fives & 255) != 0) return 3;
		if ((fours & 255) != 0) return 2;
		return (triples & 255) != 0 ? 1 : 0;
	}

	private List<Segment> waterEdges(Tile[][] tiles, int[][] heights, short[][] overlays, int plane, int x, int z, int offset)
	{
		int key = plane << 20 | x << 10 | z;
		List<Segment> edges = edgesByTile.get(key);
		if (edges == null)
		{
			edges = findWaterEdges(tiles, heights, overlays, plane, x, z, offset);
			edgesByTile.put(key, edges);
		}
		return edges;
	}

	private List<Segment> findWaterEdges(Tile[][] tiles, int[][] heights, short[][] overlays, int plane, int x, int z, int offset)
	{
		Tile tile = tileAt(tiles, plane, x, z);
		if (tile == null)
		{
			return List.of();
		}
		SceneTilePaint paint = tile.getSceneTilePaint();
		SceneTileModel model = tile.getSceneTileModel();
		int overlay = overlays[x][z];
		boolean paintedWater = isPaintedWater(paint, overlay);
		if (!paintedWater && model == null)
		{
			return List.of();
		}
		List<Segment> edges = new ArrayList<>();
		SurfaceLookup lookup = (px, pz, waterY) -> surfaceAt(tiles, heights, overlays, plane, offset, px, pz, waterY);
		int tileX = (x - offset) * TILE, tileZ = (z - offset) * TILE;
		if (paintedWater)
		{
			Vertex sw = new Vertex(tileX, heights[x][z], tileZ);
			Vertex se = new Vertex(tileX + TILE, heights[x + 1][z], tileZ);
			Vertex ne = new Vertex(tileX + TILE, heights[x + 1][z + 1], tileZ + TILE);
			Vertex nw = new Vertex(tileX, heights[x][z + 1], tileZ + TILE);
			// Adjacent painted water spans the whole side, even if its texture differs.
			addPaintSide(edges, lookup, tiles, overlays, plane, x, z - 1, sw, se);
			addPaintSide(edges, lookup, tiles, overlays, plane, x + 1, z, se, ne);
			addPaintSide(edges, lookup, tiles, overlays, plane, x, z + 1, ne, nw);
			addPaintSide(edges, lookup, tiles, overlays, plane, x - 1, z, nw, sw);
		}
		if (model != null)
		{
			int[] textures = model.getTriangleTextureId();
			int[] colors = model.getTriangleColorA();
			int[] a = model.getFaceX(), b = model.getFaceY(), c = model.getFaceZ();
			for (int i = 0; i < a.length; i++)
			{
				int texture = textures == null ? -1 : textures[i];
				if (colors[i] == UNDRAWN_COLOR || !isFluidFace(texture, overlay, model.getShape(), i))
				{
					continue;
				}
				Vertex first = vertex(model, a[i]), second = vertex(model, b[i]), third = vertex(model, c[i]);
				int winding = Integer.signum(side(first.x, first.z, second.x, second.z, third.x, third.z));
				if (winding != 0)
				{
					addModelEdge(edges, lookup, tiles, plane, x, z, tileX, tileZ, model, first, second, winding);
					addModelEdge(edges, lookup, tiles, plane, x, z, tileX, tileZ, model, second, third, winding);
					addModelEdge(edges, lookup, tiles, plane, x, z, tileX, tileZ, model, third, first, winding);
				}
			}
		}
		return edges.isEmpty() ? List.of() : edges;
	}

	private void addPaintSide(List<Segment> edges, SurfaceLookup lookup,
		Tile[][] tiles, short[][] overlays, int plane, int x, int z, Vertex a, Vertex b)
	{
		Tile neighbor = tileAt(tiles, plane, x, z);
		if (neighbor == null || !isPaintedWater(neighbor.getSceneTilePaint(), overlays[x][z]))
		{
			addEdge(edges, lookup, a, b, 1, null, neighbor == null ? null : neighbor.getSceneTileModel());
		}
	}

	private static void addModelEdge(List<Segment> edges, SurfaceLookup lookup, Tile[][] tiles, int plane, int x, int z,
		int tileX, int tileZ, SceneTileModel model, Vertex a, Vertex b, int winding)
	{
		Tile neighbor = null;
		if (a.x == b.x && (a.x == tileX || a.x == tileX + TILE))
		{
			neighbor = tileAt(tiles, plane, x + (a.x == tileX ? -1 : 1), z);
		}
		else if (a.z == b.z && (a.z == tileZ || a.z == tileZ + TILE))
		{
			neighbor = tileAt(tiles, plane, x, z + (a.z == tileZ ? -1 : 1));
		}
		addEdge(edges, lookup, a, b, winding, model, neighbor == null ? null : neighbor.getSceneTileModel());
	}

	static void addEdge(List<Segment> edges, SurfaceLookup lookup, Vertex a, Vertex b, int winding)
	{
		addEdge(edges, lookup, a, b, winding, null, null);
	}

	private static void addEdge(List<Segment> edges, SurfaceLookup lookup, Vertex a, Vertex b, int winding,
		SceneTileModel model, SceneTileModel neighbor)
	{
		int dx = b.x - a.x, dz = b.z - a.z;
		double length = Math.hypot(dx, dz);
		if (length == 0)
		{
			return;
		}
		// A smaller face can cover only part of this edge. Split at its actual
		// vertices so the uncovered span starts exactly where that face ends.
		double[] cuts = new double[1 + (model == null ? 0 : model.getVertexX().length)
			+ (neighbor == null ? 0 : neighbor.getVertexX().length)];
		int cutCount = appendCuts(cuts, 0, a, b, model);
		cutCount = appendCuts(cuts, cutCount, a, b, neighbor);
		cuts[cutCount++] = 1;
		Arrays.sort(cuts, 0, cutCount);
		addEdgeSpans(edges, lookup, a, b, winding, cuts, cutCount);
	}

	static void addEdgeSpans(List<Segment> edges, SurfaceLookup lookup, Vertex a, Vertex b, int winding,
		double[] cuts, int cutCount)
	{
		int dx = b.x - a.x, dz = b.z - a.z;
		double length = Math.hypot(dx, dz);
		double outwardX = winding * dz / length, outwardZ = -winding * dx / length;
		double start = -1;
		double spanStart = 0;
		for (int cut = 0; cut < cutCount; cut++)
		{
			double spanEnd = cuts[cut];
			if (spanEnd == spanStart) continue;
			int count = (int) Math.ceil(length * (spanEnd - spanStart) / EDGE_SAMPLE_SPACING);
			for (int i = 0; i < count; i++)
			{
				double sampleStart = spanStart + (spanEnd - spanStart) * i / count;
				double along = spanStart + (spanEnd - spanStart) * (i + 0.5) / count;
				double x = a.x + dx * along, z = a.z + dz * along;
				double y = a.y + (b.y - a.y) * along;
				boolean bank = bankOutside(lookup, x, z, y, outwardX, outwardZ);
				if (bank && start < 0)
				{
					start = sampleStart;
				}
				else if (!bank && start >= 0)
				{
					edges.add(new Segment(a, b, start, sampleStart));
					start = -1;
				}
			}
			spanStart = spanEnd;
		}
		if (start >= 0)
		{
			edges.add(new Segment(a, b, start, 1.0));
		}
	}

	private static int appendCuts(double[] cuts, int count, Vertex a, Vertex b, SceneTileModel model)
	{
		if (model == null) return count;
		int dx = b.x - a.x, dz = b.z - a.z;
		int lengthSquared = dx * dx + dz * dz;
		int[] x = model.getVertexX(), z = model.getVertexZ();
		for (int i = 0; i < x.length; i++)
		{
			if (side(a.x, a.z, b.x, b.z, x[i], z[i]) != 0) continue;
			int along = (x[i] - a.x) * dx + (z[i] - a.z) * dz;
			if (along > 0 && along < lengthSquared) cuts[count++] = along / (double) lengthSquared;
		}
		return count;
	}
	private static boolean bankOutside(SurfaceLookup lookup, double x, double z, double waterY, double outwardX, double outwardZ)
	{
		// Cross empty space until we reach the bank or find more water. An empty
		// boundary by itself is ambiguous at the edge of loaded map data.
		for (int probe : BANK_PROBES)
		{
			Surface surface = lookup.at(x + outwardX * probe, z + outwardZ * probe, waterY);
			if (surface != Surface.EMPTY)
			{
				return surface == Surface.LAND;
			}
		}
		return false;
	}

	private Surface surfaceAt(Tile[][] tiles, int[][] heights, short[][] overlays, int plane, int offset,
		double x, double z, double waterY)
	{
		int tx = (int) Math.floor(x / TILE) + offset, tz = (int) Math.floor(z / TILE) + offset;
		Tile tile = tileAt(tiles, plane, tx, tz);
		if (tile == null)
		{
			return Surface.EMPTY;
		}
		int overlay = overlays[tx][tz];
		SceneTileModel model = tile.getSceneTileModel();
		if (model != null)
		{
			int[] vx = model.getVertexX(), vy = model.getVertexY(), vz = model.getVertexZ();
			int[] a = model.getFaceX(), b = model.getFaceY(), c = model.getFaceZ();
			int[] textures = model.getTriangleTextureId(), colors = model.getTriangleColorA();
			boolean land = false;
			for (int i = 0; i < a.length; i++)
			{
				if (colors[i] == UNDRAWN_COLOR)
				{
					continue;
				}
				int va = a[i], vb = b[i], vc = c[i];
				int area = side(vx[va], vz[va], vx[vb], vz[vb], vx[vc], vz[vc]);
				if (area == 0)
				{
					continue;
				}
				double wa = side(vx[vb], vz[vb], vx[vc], vz[vc], x, z) / area;
				double wb = side(vx[vc], vz[vc], vx[va], vz[va], x, z) / area;
				double wc = 1.0 - wa - wb;
				if (Math.min(wa, Math.min(wb, wc)) >= -1e-6)
				{
					int texture = textures == null ? -1 : textures[i];
					if (isFluidFace(texture, overlay, model.getShape(), i))
					{
						return Surface.WATER;
					}
					double height = wa * vy[va] + wb * vy[vb] + wc * vy[vc];
					land |= nearWaterLevel(height, waterY);
				}
			}
			if (land)
			{
				return Surface.LAND;
			}
		}

		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint == null || paint.getNeColor() == UNDRAWN_COLOR)
		{
			return Surface.EMPTY;
		}
		if (isPaintedWater(paint, overlay))
		{
			return Surface.WATER;
		}
		double u = x / TILE - (tx - offset), v = z / TILE - (tz - offset);
		int sw = heights[tx][tz], se = heights[tx + 1][tz];
		int nw = heights[tx][tz + 1], ne = heights[tx + 1][tz + 1];
		double height = u + v <= 1.0
			? sw + u * (se - sw) + v * (nw - sw)
			: ne + (1.0 - u) * (nw - ne) + (1.0 - v) * (se - ne);
		return nearWaterLevel(height, waterY) ? Surface.LAND : Surface.EMPTY;
	}

	private static boolean nearWaterLevel(double terrainY, double waterY)
	{
		// Scene Y increases downward. Prefer terrain rising above or meeting the water.
		return terrainY >= waterY - 2 * TILE && terrainY <= waterY + TILE / 4;
	}

	private static Tile tileAt(Tile[][] tiles, int plane, int x, int z)
	{
		if (x < 0 || x >= tiles.length || z < 0 || z >= tiles[x].length)
		{
			return null;
		}
		Tile tile = tiles[x][z];
		if (tile != null && tile.getBridge() != null && tile.getBridge().getRenderLevel() == plane)
		{
			return tile.getBridge();
		}
		return tile != null && tile.getRenderLevel() == plane ? tile : null;
	}

	private boolean isPaintedWater(SceneTilePaint paint, int overlay)
	{
		return paint != null && paint.getNeColor() != UNDRAWN_COLOR && (lava ? paint.getTexture() == 31 || paint.getTexture() == 56 : TerrainBlender.isWaterPaint(paint.getTexture(), overlay));
	}

	private static Vertex vertex(SceneTileModel model, int index)
	{
		return new Vertex(model.getVertexX()[index], model.getVertexY()[index], model.getVertexZ()[index]);
	}

	private static int distanceToTile(int position)
	{
		return Math.max(0, Math.max(-position, position - TILE));
	}

	private static int side(int ax, int az, int bx, int bz, int px, int pz)
	{
		return (bx - ax) * (pz - az) - (bz - az) * (px - ax);
	}

	private static double side(int ax, int az, int bx, int bz, double px, double pz)
	{
		return (bx - ax) * (pz - az) - (bz - az) * (px - ax);
	}

	enum Surface
	{
		EMPTY,
		WATER,
		LAND
	}

	interface SurfaceLookup
	{
		Surface at(double x, double z, double waterY);
	}

	static final class Vertex
	{
		private final int x, y, z;

		Vertex(int x, int y, int z)
		{
			this.x = x;
			this.y = y;
			this.z = z;
		}
	}

	static final class Segment
	{
		private final double x, y, z, dx, dy, dz, lengthSquared;

		private Segment(Vertex a, Vertex b, double start, double end)
		{
			x = a.x + (b.x - a.x) * start;
			y = a.y + (b.y - a.y) * start;
			z = a.z + (b.z - a.z) * start;
			dx = (b.x - a.x) * (end - start);
			dy = (b.y - a.y) * (end - start);
			dz = (b.z - a.z) * (end - start);
			lengthSquared = dx * dx + dz * dz;
		}

		double distanceSquared(int px, int pz, int waterY)
		{
			double t = Math.max(0.0, Math.min(1.0, ((px - x) * dx + (pz - z) * dz) / lengthSquared));
			if (Math.abs(waterY - (y + dy * t)) > TILE)
			{
				return Double.POSITIVE_INFINITY;
			}
			double ex = px - x - dx * t, ez = pz - z - dz * t;
			return ex * ex + ez * ez;
		}
	}
}
