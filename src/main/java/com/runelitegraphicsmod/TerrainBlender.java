package com.runelitegraphicsmod;

import java.util.Arrays;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;

final class TerrainBlender
{
	static final int NO_BLEND = 1;
	private static final int TEXTURED_LAND_BLEND = 2 << 16;
	private static final int TEXTURED_LAND_ATTRIBUTE = 256;
	private static final int UNDRAWN_COLOR = 12345678;
	private static final int ZONE_SIZE = 8;
	private static final int VERTICES_PER_SIDE = ZONE_SIZE + 1;
	private static final int MAX_WATER_HEIGHT_DIFFERENCE = 32;
	private static final int MAX_LAND_HEIGHT_DIFFERENCE = 64;
	private static final int[][] ADJACENT_TILES = {{0, 1}, {0, 2}, {1, 3}, {2, 3}};
	// Overlay face ordering follows the client's stock tile shape table.
	private static final int[] OVERLAY_FACE_MASKS = {15, 2, 4, 4, 6, 6, 12, 8, 14, 56, 7, 3};
	// Textureless blue water in the game cache, including the stream west of Kourend Castle.
	private static final int BLUE_WATER_OVERLAY = 158;
	private static final int BAXTORIAN_FALLS_WATER_OVERLAY = 41;
	// Dark blue variants found beside the main pool in Earthbound Cavern.
	static final int CAVE_WATER_OVERLAY = 181;
	static final int DARK_CAVE_WATER_OVERLAY = 201;
	static final int BLUE_WATER_RGB = 0x4182af;
	private static final int POND_WATER_OVERLAY = 151;
	static final int POND_WATER_RGB = 0x7296b7;
	private static final int SWAMP_WATER_OVERLAY = 156;
	static final int SWAMP_WATER_RGB = 0x44886e;

	static boolean isSwampWaterOverlay(int overlay)
	{
		return overlay == SWAMP_WATER_OVERLAY;
	}

	static boolean isPondWaterOverlay(int overlay)
	{
		return overlay == POND_WATER_OVERLAY;
	}

	static boolean isBaxtorianFallsWaterOverlay(int overlay)
	{
		return overlay == BAXTORIAN_FALLS_WATER_OVERLAY;
	}
	private final int[][] zoneColors = new int[Constants.MAX_Z][VERTICES_PER_SIDE * VERTICES_PER_SIDE * 4];
	private final int[][] zoneWaterColors = new int[Constants.MAX_Z][VERTICES_PER_SIDE * VERTICES_PER_SIDE * 4];
	private final int[] samples = new int[8];
	private final int[] surfaces = new int[4];
	private final int[] textures = new int[4];
	private final int[] groups = new int[4];
	private final int[] waterTextures = new int[4];
	private final int[] waterGroups = new int[4];
	private final int[] modelCorners = new int[4];
	private final int[] modelSurfaces = new int[4];
	private final int[] modelTextureIds = new int[4];
	private int zoneX;
	private int zoneY;

	void startZone(int zoneX, int zoneY)
	{
		this.zoneX = zoneX * ZONE_SIZE;
		this.zoneY = zoneY * ZONE_SIZE;
		for (int[] plane : zoneColors)
		{
			Arrays.fill(plane, -1);
		}
	}

	int sharedColor(Scene scene, int plane, int x, int y, int corner, boolean water)
	{
		// Quadrants are numbered from the shared vertex, west before east and south before north.
		int vx = x + (corner >> 1);
		int vy = y + (corner & 1);
		int offsetX = vx - zoneX;
		int offsetY = vy - zoneY;
		if (offsetX < 0 || offsetX > ZONE_SIZE || offsetY < 0 || offsetY > ZONE_SIZE)
		{
			return NO_BLEND;
		}
		int index = (offsetX * VERTICES_PER_SIDE + offsetY) * 4;
		int[] planeColors = zoneColors[plane];
		if (planeColors[index] == -1)
		{
			computeColors(scene, plane, vx, vy, planeColors, index);
		}
		return (water ? zoneWaterColors[plane] : planeColors)[index + (corner ^ 3)];
	}

	private void computeColors(Scene scene, int plane, int x, int y, int[] colors, int index)
	{
		Arrays.fill(colors, index, index + 4, NO_BLEND);
		int[] waterColors = zoneWaterColors[plane];
		Arrays.fill(waterColors, index, index + 4, 0);
		Tile[][] tiles = scene.getExtendedTiles()[plane];
		if (x <= 0 || x >= tiles.length || y <= 0 || y >= tiles[x].length || y >= tiles[x - 1].length)
		{
			return;
		}
		short[][] underlays = scene.getUnderlayIds()[plane];
		short[][] overlays = scene.getOverlayIds()[plane];
		byte[][] bridges = scene.getExtendedTileSettings()[1];
		int[][] heights = scene.getTileHeights()[plane];
		int centerHeight = heights[x][y];
		Arrays.fill(surfaces, 0);
		Arrays.fill(waterGroups, 0);
		for (int quadrant = 0; quadrant < 4; quadrant++)
		{
			int east = quadrant >> 1;
			int north = quadrant & 1;
			int tx = x - 1 + east;
			int ty = y - 1 + north;
			Tile tile = tiles[tx][ty];
			if (tile == null)
			{
				continue;
			}
			boolean bridge = (bridges[tx][ty] & Constants.TILE_FLAG_BRIDGE) != 0;
			if (bridge && tile.getBridge() != null && tile.getBridge().getRenderLevel() == plane)
			{
				tile = tile.getBridge();
			}
			if (tile.getRenderLevel() != plane)
			{
				continue;
			}
			SceneTilePaint paint = tile.getSceneTilePaint();
			int underlay = underlays[tx][ty];
			int overlay = overlays[tx][ty];
			int sample = quadrant * 2;
			int texture = -1;
			int surface = 0;
			int waterTexture = -1;
			SceneTileModel model = tile.getSceneTileModel();
			if (model != null)
			{
				waterTexture = sampleWaterModel(model, tx, ty, quadrant);
				if (!bridge)
				{
					surface = sampleLandModel(model, underlay, overlay, tx, ty, quadrant, sample);
					texture = surface < 0 ? modelTextureIds[quadrant ^ 3] : -1;
				}
			}
			else
			{
				if (paint == null || paint.getNeColor() == UNDRAWN_COLOR)
				{
					continue;
				}
				texture = paint.getTexture();
				if (isWaterPaint(texture, overlay))
				{
					waterTexture = texture;
				}
				else
				{
					surface = landSurface(underlay, overlay, paint.getSwColor(), paint.getSeColor(), paint.getNwColor(), paint.getNeColor());
				}
				samples[sample] = corner(paint, east == 0, north == 0);
				samples[sample + 1] = corner(paint, east != 0, north != 0);
			}
			if (waterTexture >= 0 && hasSimilarHeight(heights, tx, ty, centerHeight, MAX_WATER_HEIGHT_DIFFERENCE))
			{
				waterTextures[quadrant] = waterTexture;
				waterGroups[quadrant] = 1 << quadrant;
			}
			if (surface == 0 || bridge || !hasSimilarHeight(heights, tx, ty, centerHeight, MAX_LAND_HEIGHT_DIFFERENCE))
			{
				continue;
			}
			surfaces[quadrant] = surface;
			textures[quadrant] = texture;
			groups[quadrant] = 1 << quadrant;
		}

		for (int[] edge : ADJACENT_TILES)
		{
			int a = edge[0], b = edge[1];
			if (waterGroups[a] != 0 && waterGroups[b] != 0 && waterGroups[a] != waterGroups[b])
			{
				mergeGroup(waterGroups, waterGroups[a] | waterGroups[b]);
			}
			int surface = surfaces[a];
			if (surface == 0 || surfaces[b] == 0 || groups[a] == groups[b])
			{
				continue;
			}
			int group = groups[a] | groups[b];
			if (!compatibleGroup(group, surfaces, textures, samples))
			{
				continue;
			}
			mergeGroup(groups, group);
		}

		for (int quadrant = 0; quadrant < 4; quadrant++)
		{
			int surface = surfaces[quadrant];
			int group = groups[quadrant];
			waterColors[index + quadrant] = packWaterTextures(waterTextures, waterGroups[quadrant]);
			if (surface < 0 && Integer.bitCount(group) > 1)
			{
				int color = averageColors(samples, group, false, textures[quadrant] >= 0);
				colors[index + quadrant] = textures[quadrant] >= 0
					? TEXTURED_LAND_BLEND | (color & 127) : tagLandColor(color, surface);
			}
		}
	}

	private static void mergeGroup(int[] groups, int group)
	{
		for (int quadrant = 0; quadrant < 4; quadrant++)
		{
			if ((group & 1 << quadrant) != 0)
			{
				groups[quadrant] = group;
			}
		}
	}

	private static boolean hasSimilarHeight(int[][] heights, int x, int y, int centerHeight, int limit)
	{
		return Math.abs(heights[x][y] - centerHeight) <= limit
			&& Math.abs(heights[x + 1][y] - centerHeight) <= limit
			&& Math.abs(heights[x][y + 1] - centerHeight) <= limit
			&& Math.abs(heights[x + 1][y + 1] - centerHeight) <= limit;
	}

	static int landSurface(int underlay, int overlay, int sw, int se, int nw, int ne)
	{
		int material = overlay != 0 ? overlay : underlay;
		return material > 0 && material < Short.MAX_VALUE && isLandColor(sw) && isLandColor(se)
			&& isLandColor(nw) && isLandColor(ne) ? -(material * 2 + (overlay == 0 ? 0 : 1)) : 0;
	}

	private static boolean isLandColor(int color)
	{
		return color > NO_BLEND && color <= 0xffff && (color & 127) >= 4;
	}

	static boolean compatibleGroup(int group, int[] surfaces, int[] textures, int[] colors)
	{
		int first = Integer.numberOfTrailingZeros(group);
		int material = surfaces[first];
		int texture = textures[first];
		boolean sameMaterial = true;
		for (int i = first + 1; i < surfaces.length; i++)
		{
			if ((group & 1 << i) == 0)
			{
				continue;
			}
			if (surfaces[i] != material)
			{
				// Keep land overlays and explicitly textured land materials separate.
				if (material > 0 || surfaces[i] >= 0 || (material & 1) != 0 || (surfaces[i] & 1) != 0 || texture >= 0)
				{
					return false;
				}
				sameMaterial = false;
			}
			if (material < 0 && textures[i] != texture)
			{
				return false;
			}
		}
		return material > 0 || averageColors(colors, group, !sameMaterial, texture >= 0) != NO_BLEND;
	}

	static int landFaceSurface(int shape, int face, int underlay, int overlay, int a, int b, int c)
	{
		int shapeIndex = shape - 1;
		if (shapeIndex < 0 || shapeIndex >= OVERLAY_FACE_MASKS.length)
		{
			return 0;
		}
		return landSurface(underlay, isOverlayFace(shape, face) ? overlay : 0, a, b, c, c);
	}

	private static boolean isOverlayFace(int shape, int face)
	{
		int shapeIndex = shape - 1;
		return shapeIndex >= 0 && shapeIndex < OVERLAY_FACE_MASKS.length
			&& (OVERLAY_FACE_MASKS[shapeIndex] & 1 << face) != 0;
	}

	private int sampleLandModel(SceneTileModel model, int underlay, int overlay, int tileX, int tileY, int quadrant, int sample)
	{
		Arrays.fill(modelCorners, 0);
		Arrays.fill(modelSurfaces, 0);
		int originX = (tileX - GraphicsModPlugin.SCENE_OFFSET) * Perspective.LOCAL_TILE_SIZE;
		int originY = (tileY - GraphicsModPlugin.SCENE_OFFSET) * Perspective.LOCAL_TILE_SIZE;
		int[] faceTextures = model.getTriangleTextureId();
		int[] colorA = model.getTriangleColorA(), colorB = model.getTriangleColorB(), colorC = model.getTriangleColorC();
		int[] faceA = model.getFaceX(), faceB = model.getFaceY(), faceC = model.getFaceZ();
		int[] vertexX = model.getVertexX(), vertexY = model.getVertexZ();
		for (int i = 0; i < faceA.length; i++)
		{
			int texture = faceTextures == null ? -1 : faceTextures[i];
			if (isWaterFace(texture, overlay, model.getShape(), i))
			{
				continue;
			}
			int surface = landFaceSurface(model.getShape(), i, underlay, overlay, colorA[i], colorB[i], colorC[i]);
			if (surface != 0)
			{
				recordModelCorner(vertexX[faceA[i]] - originX, vertexY[faceA[i]] - originY, colorA[i], surface, texture);
				recordModelCorner(vertexX[faceB[i]] - originX, vertexY[faceB[i]] - originY, colorB[i], surface, texture);
				recordModelCorner(vertexX[faceC[i]] - originX, vertexY[faceC[i]] - originY, colorC[i], surface, texture);
			}
		}
		int shared = modelCorners[quadrant ^ 3];
		int opposite = modelCorners[quadrant];
		if (shared <= 0)
		{
			return 0;
		}
		int surface = modelSurfaces[quadrant ^ 3];
		samples[sample] = shared;
		samples[sample + 1] = opposite > 0 && modelSurfaces[quadrant] == surface
			&& modelTextureIds[quadrant] == modelTextureIds[quadrant ^ 3] ? opposite : shared;
		return surface;
	}

	private static int sampleWaterModel(SceneTileModel model, int tileX, int tileY, int quadrant)
	{
		int[] faceTextures = model.getTriangleTextureId();
		if (faceTextures == null)
		{
			return -1;
		}
		int corner = quadrant ^ 3;
		int x = (tileX - GraphicsModPlugin.SCENE_OFFSET + (corner >> 1)) * Perspective.LOCAL_TILE_SIZE;
		int y = (tileY - GraphicsModPlugin.SCENE_OFFSET + (corner & 1)) * Perspective.LOCAL_TILE_SIZE;
		int[] faceA = model.getFaceX(), faceB = model.getFaceY(), faceC = model.getFaceZ();
		int[] vertexX = model.getVertexX(), vertexY = model.getVertexZ();
		int[] colors = model.getTriangleColorA();
		for (int i = 0; i < faceA.length; i++)
		{
			int a = faceA[i], b = faceB[i], c = faceC[i];
			boolean touchesCorner = (vertexX[a] == x && vertexY[a] == y) || (vertexX[b] == x && vertexY[b] == y)
				|| (vertexX[c] == x && vertexY[c] == y);
			if (touchesCorner)
			{
				int texture = faceTextures[i];
				if (isWaterTexture(texture) && colors[i] != UNDRAWN_COLOR)
				{
					// Use an actual water face at this corner, including on mixed shore models.
					return texture;
				}
			}
		}
		return -1;
	}

	private void recordModelCorner(int x, int y, int color, int surface, int texture)
	{
		int corner = cornerIndex(x, y);
		if (corner >= 0)
		{
			int previous = modelCorners[corner];
			modelCorners[corner] = previous == 0 || (previous == color && modelSurfaces[corner] == surface
				&& modelTextureIds[corner] == texture) ? color : -1;
			modelSurfaces[corner] = surface;
			modelTextureIds[corner] = texture;
		}
	}

	static int cornerIndex(int x, int y)
	{
		int size = Perspective.LOCAL_TILE_SIZE;
		return (x == 0 || x == size) && (y == 0 || y == size) ? (x == 0 ? 0 : 2) + (y == 0 ? 0 : 1) : -1;
	}

	static int interpolateLandColor(int[] corners, int x, int y, int original, int surface)
	{
		int size = Perspective.LOCAL_TILE_SIZE;
		if (x < 0 || x > size || y < 0 || y > size)
		{
			return NO_BLEND;
		}
		int hue = original >> 10;
		int saturation = original >> 7 & 7;
		int hueOffset = 0, saturationOffset = 0;
		boolean hasBlend = false;
		for (int i = 0; i < corners.length; i++)
		{
			if (corners[i] >> 16 != surface)
			{
				continue;
			}
			int color = corners[i] & 0xffff;
			int weight = ((i & 2) == 0 ? size - x : x) * ((i & 1) == 0 ? size - y : y);
			hueOffset += hueDistance(color >> 10, hue) * weight;
			saturationOffset += ((color >> 7 & 7) - saturation) * weight;
			hasBlend |= weight != 0;
		}
		if (!hasBlend)
		{
			return NO_BLEND;
		}
		float area = size * size;
		int color = ((Math.round(hue + hueOffset / area) & 63) << 10)
			| (Math.round(saturation + saturationOffset / area) << 7) | (original & 127);
		return tagLandColor(color, surface);
	}

	static int tagLandColor(int color, int surface)
	{
		return color > NO_BLEND ? (surface << 16) | color : NO_BLEND;
	}

	static boolean isWaterTexture(int texture)
	{
		return (texture >= 130 && texture <= 189) || texture == 1 || texture == 24 || texture == 25 || texture == 208;
	}

	static boolean isWaterPaint(int texture, int overlay)
	{
		return isWaterTexture(texture) || (texture == -1 && isUntexturedWaterOverlay(overlay));
	}

	static boolean isWaterFace(int texture, int overlay, int shape, int face)
	{
		return isWaterTexture(texture)
			|| (texture == -1 && isUntexturedWaterOverlay(overlay) && isOverlayFace(shape, face));
	}

	static boolean isCaveWaterOverlay(int overlay)
	{
		return overlay == CAVE_WATER_OVERLAY || overlay == DARK_CAVE_WATER_OVERLAY;
	}

	private static boolean isUntexturedWaterOverlay(int overlay)
	{
		return overlay == BLUE_WATER_OVERLAY || isBaxtorianFallsWaterOverlay(overlay)
			|| isCaveWaterOverlay(overlay)
			|| isPondWaterOverlay(overlay) || isSwampWaterOverlay(overlay);
	}

	static int packWaterTextures(int[] textures, int group)
	{
		int packed = 0;
		for (int quadrant = 0; quadrant < textures.length; quadrant++)
		{
			if ((group & 1 << quadrant) != 0)
			{
				// Keep duplicates so each connected tile contributes equally to the shared corner.
				packed |= (textures[quadrant] + 1) << (quadrant * 8);
			}
		}
		return packed;
	}

	static int blendForTexture(int blend, int texture)
	{
		if (texture == 0)
		{
			return blend < 0 ? blend & 0xffff : NO_BLEND;
		}
		return blend >>> 16 == 2 && !isWaterTexture(texture - 1) ? TEXTURED_LAND_ATTRIBUTE | (blend & 127) : 0;
	}

	private static int corner(SceneTilePaint paint, boolean east, boolean north)
	{
		if (east)
		{
			return north ? paint.getNeColor() : paint.getSeColor();
		}
		return north ? paint.getNwColor() : paint.getSwColor();
	}

	static int averageColors(int[] colors, int group)
	{
		return averageColors(colors, group, false, false);
	}

	private static int averageColors(int[] colors, int group, boolean differentMaterials, boolean textured)
	{
		int referenceHue = colors[Integer.numberOfTrailingZeros(group) * 2] >> 10;
		int minHue = 0, maxHue = 0;
		int minSaturation = 7, maxSaturation = 0;
		int minLightness = 127, maxLightness = 0;
		int sumHue = 0, sumSaturation = 0, sumLightness = 0;
		for (int i = 0; i < colors.length; i++)
		{
			if ((group & 1 << (i / 2)) == 0)
			{
				continue;
			}
			int color = colors[i];
			if (!isLandColor(color))
			{
				return NO_BLEND;
			}
			int hue = hueDistance(color >> 10, referenceHue);
			int saturation = color >> 7 & 7;
			int lightness = color & 127;
			if (saturation > 1)
			{
				minHue = Math.min(minHue, hue);
				maxHue = Math.max(maxHue, hue);
			}
			minSaturation = Math.min(minSaturation, saturation);
			maxSaturation = Math.max(maxSaturation, saturation);
			minLightness = Math.min(minLightness, lightness);
			maxLightness = Math.max(maxLightness, lightness);
			int weight = (i & 1) == 0 ? 3 : 2;
			sumHue += hue * weight;
			sumSaturation += saturation * weight;
			sumLightness += lightness * weight;
		}
		if (maxLightness - minLightness > (textured ? 12 : differentMaterials ? 16 : 24)
			|| (!textured && (maxHue - minHue > (differentMaterials ? 4 : 5)
			|| maxSaturation - minSaturation > (differentMaterials ? 1 : 2))))
		{
			return NO_BLEND;
		}
		int weight = Integer.bitCount(group) * 5;
		int half = weight / 2;
		int hue = maxSaturation <= 1 ? referenceHue : (referenceHue + Math.floorDiv(sumHue + half, weight)) & 63;
		return (hue << 10) | ((sumSaturation + half) / weight << 7) | ((sumLightness + half) / weight);
	}

	private static int hueDistance(int hue, int reference)
	{
		return ((hue - reference + 32) & 63) - 32;
	}
}
