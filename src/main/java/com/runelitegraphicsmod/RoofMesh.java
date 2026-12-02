package com.runelitegraphicsmod;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;

/** Opaque roof triangles stored in the same zone-local coordinates as the renderer. */
final class RoofMesh
{
	private static final int TILE = Perspective.LOCAL_TILE_SIZE;
	private static final int ZONE_SIZE = Constants.CHUNK_SIZE * TILE;
	private static final int ZONE_OFFSET = GraphicsModPlugin.SCENE_OFFSET / Constants.CHUNK_SIZE;
	int roofId;
	private final short[] vertices;
	private int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
	private int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

	private RoofMesh(int roofId, short[] vertices)
	{
		this.roofId = roofId;
		this.vertices = vertices;
		for (int i = 0; i < vertices.length; i += 3)
		{
			minX = Math.min(minX, vertices[i]);
			maxX = Math.max(maxX, vertices[i]);
			minY = Math.min(minY, vertices[i + 1]);
			maxY = Math.max(maxY, vertices[i + 1]);
			minZ = Math.min(minZ, vertices[i + 2]);
			maxZ = Math.max(maxZ, vertices[i + 2]);
		}
	}

	static RoofMesh fromVertices(int roofId, IntBuffer buffer, int start, int end)
	{
		int stride = Zone.VERT_SIZE / Integer.BYTES;
		short[] positions = new short[(end - start) / stride * 3];
		for (int i = start, out = 0; i < end; i += stride)
		{
			int xy = buffer.get(i);
			positions[out++] = (short) xy;
			positions[out++] = (short) (xy >> 16);
			positions[out++] = (short) buffer.get(i + 1);
		}
		return new RoofMesh(roofId, positions);
	}

	static final class Index
	{
		private final int width, depth;
		private final List<List<PlacedRoof>> cells;
		private final TraceCache cameraTrace = new TraceCache();
		private final TraceCache hoverTrace = new TraceCache();

		Index(Zone[][] zones)
		{
			width = zones.length;
			depth = zones[0].length;
			cells = new ArrayList<>(width * depth);
			for (int i = 0; i < width * depth; i++) cells.add(new ArrayList<>());
			for (int x = 0; x < width; x++)
			{
				for (int z = 0; z < depth; z++)
				{
					int baseX = (x - ZONE_OFFSET) * ZONE_SIZE, baseZ = (z - ZONE_OFFSET) * ZONE_SIZE;
					indexMeshes(zones[x][z].roofMeshes, baseX, baseZ, false);
					indexMeshes(zones[x][z].hoverMeshes, baseX, baseZ, true);
				}
			}
		}

		private void indexMeshes(List<RoofMesh> meshes, int baseX, int baseZ, boolean hoverOnly)
		{
			for (RoofMesh mesh : meshes)
					{
						PlacedRoof roof = new PlacedRoof(mesh, baseX, baseZ, hoverOnly);
						// Index overhangs in every cell their geometry reaches.
						for (int ix = cell(baseX + mesh.minX, width); ix <= cell(baseX + mesh.maxX, width); ix++)
						{
							for (int iz = cell(baseZ + mesh.minZ, depth); iz <= cell(baseZ + mesh.maxZ, depth); iz++)
							{
								cells.get(ix * depth + iz).add(roof);
							}
						}
					}
		}

		private static int cell(float coordinate, int size)
		{
			int index = (int) Math.floor(coordinate / ZONE_SIZE) + ZONE_OFFSET;
			return Math.max(0, Math.min(size - 1, index));
		}

		Set<Integer> trace(int radius, float cameraX, float cameraY, float cameraZ,
			float targetX, float targetY, float targetZ)
		{
			return trace(radius, cameraX, cameraY, cameraZ, targetX, targetY, targetZ, false);
		}

		Set<Integer> trace(int radius, float cameraX, float cameraY, float cameraZ,
			float targetX, float targetY, float targetZ, boolean includeBuildingObjects)
		{
			TraceCache cache = includeBuildingObjects ? hoverTrace : cameraTrace;
			if (cache.hits != null && cache.radius == radius
				&& cache.cameraX == cameraX && cache.cameraY == cameraY && cache.cameraZ == cameraZ
				&& cache.targetX == targetX && cache.targetY == targetY && cache.targetZ == targetZ)
			{
				return cache.hits;
			}
			cache.hits = java.util.Collections.unmodifiableSet(
				traceMeshes(radius, cameraX, cameraY, cameraZ, targetX, targetY, targetZ, includeBuildingObjects));
			cache.radius = radius;
			cache.cameraX = cameraX;
			cache.cameraY = cameraY;
			cache.cameraZ = cameraZ;
			cache.targetX = targetX;
			cache.targetY = targetY;
			cache.targetZ = targetZ;
			return cache.hits;
		}

		private Set<Integer> traceMeshes(int radius, float cameraX, float cameraY, float cameraZ,
			float targetX, float targetY, float targetZ, boolean includeBuildingObjects)
		{
			float dx = targetX - cameraX, dy = targetY - cameraY, dz = targetZ - cameraZ;
			float distance = radius > 0 ? (float) Math.hypot(dx, dz) : 0f;
			int lanes = distance == 0f ? 0 : (radius + TILE / 4 - 1) / (TILE / 4);
			List<Segment> segments = new ArrayList<>();
			segments.add(new Segment(cameraX, cameraY, cameraZ, targetX, targetY, targetZ, false));
			if (lanes > 0)
			{
				float taper = Math.max(0f, 1f - TILE / distance);
				for (int lane = -lanes; lane <= lanes; lane++)
				{
					if (lane == 0) continue;
					float width = radius * (float) lane / lanes;
					float sideX = -dz / distance * width, sideZ = dx / distance * width;
					float bendX = cameraX + taper * dx + sideX;
					float bendY = cameraY + taper * dy;
					float bendZ = cameraZ + taper * dz + sideZ;
					if (taper > 0f)
					{
						segments.add(new Segment(cameraX + sideX, cameraY, cameraZ + sideZ, bendX, bendY, bendZ, true));
					}
					else
					{
						bendX = cameraX + sideX * distance / TILE;
						bendZ = cameraZ + sideZ * distance / TILE;
					}
					segments.add(new Segment(bendX, bendY, bendZ, targetX, targetY, targetZ, false));
				}
			}

			Set<Integer> hits = new HashSet<>();
			float left = Math.min(cameraX, targetX) - radius, right = Math.max(cameraX, targetX) + radius;
			float front = Math.min(cameraZ, targetZ) - radius, back = Math.max(cameraZ, targetZ) + radius;
			float top = Math.min(cameraY, targetY), bottom = Math.max(cameraY, targetY);
			Set<PlacedRoof> tested = new HashSet<>();
			int lastX = cell(right, width);
			float inverseDx = dx == 0f ? 0f : 1f / dx;
			for (int x = cell(left, width); x <= lastX; x++)
			{
				float columnFront = front, columnBack = back;
				if (dx != 0f)
				{
					// All side lanes lie within the radius of the central segment.
					// The first and last columns also index geometry beyond the scene grid.
					float padding = radius + 0.01f;
					float columnLeft = x == 0 ? left - padding : (x - ZONE_OFFSET) * ZONE_SIZE - padding;
					float columnRight = x == width - 1 ? right + padding : (x + 1 - ZONE_OFFSET) * ZONE_SIZE + padding;
					float enter = (columnLeft - cameraX) * inverseDx;
					float exit = (columnRight - cameraX) * inverseDx;
					float startZ = cameraZ + dz * Math.max(0f, Math.min(enter, exit));
					float endZ = cameraZ + dz * Math.min(1f, Math.max(enter, exit));
					columnFront = Math.max(front, Math.min(startZ, endZ) - padding);
					columnBack = Math.min(back, Math.max(startZ, endZ) + padding);
				}
				int lastZ = cell(columnBack, depth);
				for (int z = cell(columnFront, depth); z <= lastZ; z++)
				{
					for (PlacedRoof roof : cells.get(x * depth + z))
					{
						RoofMesh mesh = roof.mesh;
						if ((!includeBuildingObjects && roof.hoverOnly) || hits.contains(mesh.roofId)
							|| right < mesh.minX + roof.baseX || left > mesh.maxX + roof.baseX
							|| back < mesh.minZ + roof.baseZ || front > mesh.maxZ + roof.baseZ
							|| bottom < mesh.minY || top > mesh.maxY || !tested.add(roof)) continue;
						for (Segment segment : segments)
						{
							if (mesh.intersects(segment, roof.baseX, roof.baseZ))
							{
								hits.add(mesh.roofId);
								break;
							}
						}
					}
				}
			}
			return hits;
		}
	}

	private static final class TraceCache
	{
		int radius;
		float cameraX, cameraY, cameraZ;
		float targetX, targetY, targetZ;
		Set<Integer> hits;
	}

	private static final class PlacedRoof
	{
		final RoofMesh mesh;
		final int baseX, baseZ;
		final boolean hoverOnly;

		PlacedRoof(RoofMesh mesh, int baseX, int baseZ, boolean hoverOnly)
		{
			this.mesh = mesh;
			this.baseX = baseX;
			this.baseZ = baseZ;
			this.hoverOnly = hoverOnly;
		}
	}

	private boolean intersects(Segment ray, int baseX, int baseZ)
	{
		// Reject meshes outside the projected segment before walking their triangles.
		float centerX = ray.x - baseX - (minX + maxX) * 0.5f + ray.dx * 0.5f;
		float centerZ = ray.z - baseZ - (minZ + maxZ) * 0.5f + ray.dz * 0.5f;
		float extentX = (maxX - minX) * 0.5f + 0.01f;
		float extentZ = (maxZ - minZ) * 0.5f + 0.01f;
		float absDx = Math.abs(ray.dx), absDz = Math.abs(ray.dz);
		if (Math.abs(centerX) > extentX + absDx * 0.5f
			|| Math.abs(centerZ) > extentZ + absDz * 0.5f
			|| Math.abs(centerX * ray.dz - centerZ * ray.dx) > extentX * absDz + extentZ * absDx)
		{
			return false;
		}

		float startX = ray.x - baseX, startZ = ray.z - baseZ;
		// Möller–Trumbore with the unnormalized segment direction, so t is in [0, 1].
		for (int i = 0; i < vertices.length; i += 9)
		{
			float ax = vertices[i], ay = vertices[i + 1], az = vertices[i + 2];
			float e1x = vertices[i + 3] - ax, e1y = vertices[i + 4] - ay, e1z = vertices[i + 5] - az;
			float e2x = vertices[i + 6] - ax, e2y = vertices[i + 7] - ay, e2z = vertices[i + 8] - az;
			float px = ray.dy * e2z - ray.dz * e2y;
			float py = ray.dz * e2x - ray.dx * e2z;
			float pz = ray.dx * e2y - ray.dy * e2x;
			float determinant = e1x * px + e1y * py + e1z * pz;
			if (Math.abs(determinant) < 0.0001f) continue;
			float inverse = 1f / determinant;
			float sx = startX - ax, sy = ray.y - ay, sz = startZ - az;
			float u = (sx * px + sy * py + sz * pz) * inverse;
			if (u < 0f || u > 1f) continue;
			float qx = sy * e1z - sz * e1y;
			float qy = sz * e1x - sx * e1z;
			float qz = sx * e1y - sy * e1x;
			float v = (ray.dx * qx + ray.dy * qy + ray.dz * qz) * inverse;
			if (v < 0f || u + v > 1f) continue;
			float t = (e2x * qx + e2y * qy + e2z * qz) * inverse;
			if (t >= 0f && (t < 1f || (ray.includeEnd && t == 1f))) return true;
		}
		return false;
	}

	private static final class Segment
	{
		final float x, y, z, dx, dy, dz;
		final boolean includeEnd;

		Segment(float x, float y, float z, float endX, float endY, float endZ, boolean includeEnd)
		{
			this.x = x;
			this.y = y;
			this.z = z;
			this.dx = endX - x;
			this.dy = endY - y;
			this.dz = endZ - z;
			this.includeEnd = includeEnd;
		}
	}
}
