/*
 * Copyright (c) 2025, Adam <Adam@sigterm.info>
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

import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.Scene;
import net.runelite.api.WorldView;
import static com.runelitegraphicsmod.ModelUploader.MAX_DIAMETER;
import static com.runelitegraphicsmod.ModelUploader.MAX_VERTEX_COUNT;
import static com.runelitegraphicsmod.GraphicsModPlugin.uniBase;
import static com.runelitegraphicsmod.GraphicsModPlugin.uniDitherRoof;
import static com.runelitegraphicsmod.GraphicsModPlugin.uniRoofOpening;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL33C.*;

@Slf4j
@RequiredArgsConstructor
class Zone
{
	// Zone vertex format
	// index 0: short vec3(x, y, z)
	// index 1: int abhsl
	// index 2: short vec4(id, u, v, 0)
	static final int VERT_SIZE = 20;

	int glVao;
	int bufLen;

	private int glVaoA;
	int bufLenA;

	int sizeO, sizeA;
	private VBO vboO, vboA;

	boolean initialized; // whether the zone vao and vbos are ready
	int[] waterBounds;
	int[] waterRanges;
	float[] shorelineSegments;
	private int shorelineTexture;
	float[] lavaSegments;
	private int lavaTexture;
	int backgroundStart, backgroundEnd;
	boolean hasBackground;
	boolean dirty; // whether the zone has temporary modifications
	boolean invalidate; // whether the zone needs rebuilding

	int[] levelOffsets = new int[4]; // buffer pos in ints for the end of the level

	int[][] rids;
	int[][] roofStart;
	int[][] roofEnd;

	final List<AlphaModel> alphaModels = new ArrayList<>(0);
	final List<RoofMesh> roofMeshes = new ArrayList<>(0);
	final List<RoofMesh> hoverMeshes = new ArrayList<>(0);

	static final class Geometry
	{
		final IntBuffer opaque;
		final IntBuffer alpha;

		Geometry(int opaqueFaces, int alphaFaces)
		{
			opaque = allocate(opaqueFaces);
			alpha = allocate(alphaFaces);
		}

		private static IntBuffer allocate(int faces)
		{
			return faces == 0 ? null : IntBuffer.allocate(faces * 3 * (VERT_SIZE / Integer.BYTES));
		}
	}

	void uploadStatic(Geometry geometry)
	{
		assert glVao == 0;
		assert glVaoA == 0;

		if (geometry.opaque != null && geometry.opaque.position() > 0)
		{
			vboO = new VBO(geometry.opaque.position() * Integer.BYTES);
			vboO.uploadStatic(geometry.opaque);
			glVao = glGenVertexArrays();
			if (glVao == 0) throw new IllegalStateException("Unable to allocate an opaque zone vertex array");
			setupVao(glVao, vboO.bufId);
			bufLen = vboO.len / (VERT_SIZE / Integer.BYTES);
		}

		if (geometry.alpha != null && geometry.alpha.position() > 0)
		{
			vboA = new VBO(geometry.alpha.position() * Integer.BYTES);
			vboA.uploadStatic(geometry.alpha);
			glVaoA = glGenVertexArrays();
			if (glVaoA == 0) throw new IllegalStateException("Unable to allocate an alpha zone vertex array");
			setupVao(glVaoA, vboA.bufId);
			bindStaticAlphaModels(glVaoA);
			bufLenA = vboA.len / (VERT_SIZE / Integer.BYTES);
		}
	}

	void bindStaticAlphaModels(int vao)
	{
		// The loader records draw ranges before the client thread creates the vertex array.
		for (AlphaModel model : alphaModels)
		{
			assert !model.isTemp();
			model.vao = vao;
		}
	}

	void free()
	{
		if (shorelineTexture != 0)
		{
			glDeleteTextures(shorelineTexture);
			shorelineTexture = 0;
		}
		shorelineSegments = null;
		if (lavaTexture != 0) glDeleteTextures(lavaTexture);
		lavaTexture = 0;
		lavaSegments = null;
		if (vboO != null)
		{
			vboO.destroy();
			vboO = null;
		}

		if (vboA != null)
		{
			vboA.destroy();
			vboA = null;
		}

		if (glVao != 0)
		{
			glDeleteVertexArrays(glVao);
			glVao = 0;
		}

		if (glVaoA != 0)
		{
			glDeleteVertexArrays(glVaoA);
			glVaoA = 0;
		}

		// don't add permanent alphamodels to the cache as permanent alphamodels are always allocated
		// to avoid having to synchronize the cache
		alphaModels.clear();
		roofMeshes.clear();
		hoverMeshes.clear();
	}

	boolean bindShorelineSegments()
	{
		if (shorelineTexture != 0)
		{
			glBindTexture(GL_TEXTURE_2D, shorelineTexture);
			return true;
		}
		if (shorelineSegments == null)
		{
			return false;
		}
		// The first row holds tile/plane headers, followed by bank colors and segment endpoints.
		int width = 256;
		int rowSize = width * 4;
		int height = (shorelineSegments.length + rowSize - 1) / rowSize;
		float[] data = java.util.Arrays.copyOf(shorelineSegments, rowSize * height);
		shorelineTexture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D, shorelineTexture);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, width, height, 0, GL_RGBA, GL_FLOAT, data);
		shorelineSegments = null;
		return true;
	}

	boolean bindLavaSegments()
	{
		if (lavaTexture != 0)
		{
			glBindTexture(GL_TEXTURE_2D, lavaTexture);
			return true;
		}
		if (lavaSegments == null) return false;
		int rowSize = 256 * 4;
		int height = (lavaSegments.length + rowSize - 1) / rowSize;
		float[] data = java.util.Arrays.copyOf(lavaSegments, rowSize * height);
		lavaTexture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D, lavaTexture);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 256, height, 0, GL_RGBA, GL_FLOAT, data);
		lavaSegments = null;
		return true;
	}

	private void setupVao(int vao, int buffer)
	{
		glBindVertexArray(vao);
		glBindBuffer(GL_ARRAY_BUFFER, buffer);

		glEnableVertexAttribArray(0);
		glVertexAttribPointer(0, 4, GL_SHORT, false, VERT_SIZE, 0);

		glEnableVertexAttribArray(1);
		glVertexAttribIPointer(1, 1, GL_INT, VERT_SIZE, 8);

		glEnableVertexAttribArray(2);
		glVertexAttribIPointer(2, 4, GL_SHORT, VERT_SIZE, 12);

		glBindVertexArray(0);
		glBindBuffer(GL_ARRAY_BUFFER, 0);
	}

	void updateRoofs(Map<Integer, Integer> updates)
	{
		for (int level = 0; level < 4; ++level)
		{
			for (int i = 0; i < rids[level].length; ++i)
			{
				rids[level][i] = updates.getOrDefault(rids[level][i], rids[level][i]);
			}
		}

		for (AlphaModel m : alphaModels)
		{
			m.rid = (short) (int) updates.getOrDefault((int) m.rid, (int) m.rid);
		}
		for (RoofMesh mesh : roofMeshes)
		{
			mesh.roofId = updates.getOrDefault(mesh.roofId, mesh.roofId);
		}
		for (RoofMesh mesh : hoverMeshes)
		{
			mesh.roofId = updates.getOrDefault(mesh.roofId, mesh.roofId);
		}
	}

	private static final int NUM_DRAW_RANGES = 512;
	private static final IntBuffer drawOff = BufferUtils.createIntBuffer(NUM_DRAW_RANGES);
	private static final IntBuffer drawEnd = BufferUtils.createIntBuffer(NUM_DRAW_RANGES);

	private void convertForDraw(int vertSize)
	{
		assert drawOff.position() == drawEnd.position();

		drawOff.flip();
		drawEnd.flip();

		for (int i = 0; i < drawOff.limit(); ++i)
		{
			int off = drawOff.get(i);
			int end = drawEnd.get(i);

			assert end >= off;

			// convert from bytes to verts
			off /= vertSize >> 2;
			end /= vertSize >> 2;

			end -= off; // convert from end pos to length

			drawOff.put(i, off);
			drawEnd.put(i, end);
		}
	}

	private final java.util.Set<RoofOpening.Opening> roofOpenings = new java.util.HashSet<>();

	void renderBackground(int zx, int zz, int baseUniform)
	{
		if (backgroundEnd <= backgroundStart) return;
		glUniform3i(baseUniform, zx << 10, 0, zz << 10);
		glBindVertexArray(glVao);
		glDrawArrays(GL_TRIANGLES, backgroundStart / (VERT_SIZE / Integer.BYTES),
			(backgroundEnd - backgroundStart) / (VERT_SIZE / Integer.BYTES));
	}
	// The shader discards cells only when coverage is strictly above their threshold.
	private static final float FIRST_DITHER_THRESHOLD = 0.5f / 16f;
	private static final float LAST_DITHER_THRESHOLD = 15.5f / 16f;

	void renderOpaque(int zx, int zz, int minLevel, int currentLevel, int maxLevel, Set<Integer> hiddenRoofIds,
		java.util.Map<Integer, RoofOpening.Opening> fadingRoofIds, boolean waterOnly)
	{
		int[] filter = waterOnly ? waterRanges : null;
		int maxRanges = filter == null ? 0 : filter.length / 2;
		for (int level = minLevel; level <= maxLevel; level++)
		{
			maxRanges += rids[level].length + 1;
		}
		if (maxRanges > NUM_DRAW_RANGES) filter = null;
		drawOff.clear();
		drawEnd.clear();
		roofOpenings.clear();

		for (int level = minLevel; level <= maxLevel; ++level)
		{
			int[] rids = this.rids[level];
			int[] roofStart = this.roofStart[level];
			int[] roofEnd = this.roofEnd[level];

			if (rids.length == 0 || (hiddenRoofIds.isEmpty() && fadingRoofIds.isEmpty()) || level <= currentLevel)
			{
				// draw the whole level
				int start = level == 0 ? 0 : this.levelOffsets[level - 1];
				int end = this.levelOffsets[level];
				pushOpaqueRange(start, end, filter);
				continue;
			}

			for (int roofIdx = 0; roofIdx < rids.length; ++roofIdx)
			{
				int rid = rids[roofIdx];
				if (rid <= 0) continue;
				RoofOpening.Opening opening = fadingRoofIds.get(rid);
				if (opening != null)
				{
					float coverage = opening.ditherCoverage();
					if (coverage > LAST_DITHER_THRESHOLD || roofEnd[roofIdx] <= roofStart[roofIdx]) continue;
					if (coverage <= FIRST_DITHER_THRESHOLD)
					{
						pushOpaqueRange(roofStart[roofIdx], roofEnd[roofIdx], filter);
					}
					else
					{
						roofOpenings.add(opening);
					}
				}
				else if (!hiddenRoofIds.contains(rid))
				{
					// draw the roof
					assert roofEnd[roofIdx] >= roofStart[roofIdx];
					if (roofEnd[roofIdx] > roofStart[roofIdx])
					{
						pushOpaqueRange(roofStart[roofIdx], roofEnd[roofIdx], filter);
					}
				}
			}

			// push from the end of the last roof to the end of the level
			int endpos = level == 0 ? 0 : this.levelOffsets[level - 1];
			for (int roofIdx = rids.length - 1; roofIdx >= 0; --roofIdx)
			{
				int rid = rids[roofIdx];
				if (rid > 0)
				{
					endpos = roofEnd[roofIdx];
					break;
				}
			}
			// draw the non roofs
			pushOpaqueRange(endpos, this.levelOffsets[level], filter);
		}

		if (drawOff.position() == 0 && roofOpenings.isEmpty())
		{
			return;
		}

		glUniform3i(uniBase, zx << 10, 0, zz << 10);
		glBindVertexArray(glVao);
		drawOpaqueRanges();
		if (roofOpenings.isEmpty()) return;
		glUniform1i(uniDitherRoof, 1);
		drawOff.clear();
		drawEnd.clear();
		RoofOpening.Opening batch = null;
		for (RoofOpening.Opening opening : roofOpenings)
		{
			if (batch != null && (maxRanges > NUM_DRAW_RANGES
				|| opening.ditherCoverage() != batch.ditherCoverage()))
			{
				drawDitheredRanges(batch);
				drawOff.clear();
				drawEnd.clear();
			}
			batch = opening;
			for (int level = Math.max(minLevel, currentLevel + 1); level <= maxLevel; ++level)
			{
				for (int i = 0; i < rids[level].length; ++i)
				{
					if (fadingRoofIds.get(rids[level][i]) == opening)
						pushOpaqueRange(roofStart[level][i], roofEnd[level][i], filter);
				}
			}
		}
		drawDitheredRanges(batch);
		glUniform1i(uniDitherRoof, 0);
	}

	private static void pushOpaqueRange(int start, int end, int[] filter)
	{
		if (filter == null)
		{
			pushRange(start, end);
			return;
		}
		int first = 0;
		int limit = filter.length / 2;
		while (first < limit)
		{
			int mid = (first + limit) >>> 1;
			if (filter[mid * 2 + 1] <= start) first = mid + 1;
			else limit = mid;
		}
		for (int i = first * 2; i < filter.length && filter[i] < end; i += 2)
		{
			pushRange(Math.max(start, filter[i]), Math.min(end, filter[i + 1]));
		}
	}

	static void applyRoofOpening(RoofOpening.Opening opening)
	{
		glUniform1f(uniRoofOpening, opening.ditherCoverage());
	}

	private void drawDitheredRanges(RoofOpening.Opening opening)
	{
		if (drawOff.position() == 0) return;
		applyRoofOpening(opening);
		drawOpaqueRanges();
	}

	private void drawOpaqueRanges()
	{
		convertForDraw(VERT_SIZE);

		if (drawOff.limit() > 0)
		{
			glMultiDrawArrays(GL_TRIANGLES, drawOff, drawEnd);
		}
	}

	private static void pushRange(int start, int end)
	{
		assert end >= start;

		if (start == end)
		{
			return;
		}

		int idx = drawEnd.position();
		if (idx > 0 && drawEnd.get(idx - 1) == start)
		{
			drawEnd.put(idx - 1, end);
		}
		else if (!drawEnd.hasRemaining())
		{
			log.debug("draw ranges exhausted");
		}
		else
		{
			drawOff.put(start);
			drawEnd.put(end);
		}
	}

	static class AlphaModel
	{
		int id;
		int startpos, endpos;
		short x, y, z; // local position
		short rid;
		int vao;
		byte level;
		byte lx, lz, ux, uz; // lower/upper zone coords
		byte zofx, zofz; // for temp alpha models, offset of source zone from target zone
		byte flags;

		// only set for static geometry as they require sorting
		int radius;
		int[] packedFaces;

		static final int SKIP = 1; // temporary model is in a closer zone
		static final int TEMP = 2; // temporary model added to a closer zone

		boolean isTemp()
		{
			return packedFaces == null;
		}
	}

	static final Queue<AlphaModel> modelCache = new ArrayDeque<>();

	void addAlphaModel(Model model, int startpos, int endpos, int x, int y, int z, int lx, int lz, int ux, int uz, int rid, int level, int id)
	{
		AlphaModel m = new AlphaModel();
		m.id = id;
		m.startpos = startpos;
		m.endpos = endpos;
		m.x = (short) x;
		m.y = (short) y;
		m.z = (short) z;
		m.rid = (short) rid;
		m.level = (byte) level;
		if (lx > -1)
		{
			m.lx = (byte) lx;
			m.lz = (byte) lz;
			m.ux = (byte) ux;
			m.uz = (byte) uz;
		}
		else
		{
			m.lx = m.lz = m.ux = m.uz = -1;
		}

		int faceCount = model.getFaceCount();
		int[] color3 = model.getFaceColors3();
		byte[] transparencies = model.getFaceTransparencies();
		float[] vertexX = model.getVerticesX();
		float[] vertexY = model.getVerticesY();
		float[] vertexZ = model.getVerticesZ();
		int[] indices1 = model.getFaceIndices1();
		int[] indices2 = model.getFaceIndices2();
		int[] indices3 = model.getFaceIndices3();

		int minX = Integer.MAX_VALUE, minY = minX, minZ = minY;
		int maxX = Integer.MIN_VALUE, maxY = maxX, maxZ = maxY;

		for (int f = 0; f < faceCount; ++f)
		{
			if (color3[f] == -2 || transparencies[f] == 0)
			{
				continue;
			}

			int fx = (int) (vertexX[indices1[f]] + vertexX[indices2[f]] + vertexX[indices3[f]]);
			int fy = (int) (vertexY[indices1[f]] + vertexY[indices2[f]] + vertexY[indices3[f]]);
			int fz = (int) (vertexZ[indices1[f]] + vertexZ[indices2[f]] + vertexZ[indices3[f]]);

			minX = Math.min(minX, fx);
			maxX = Math.max(maxX, fx);
			minY = Math.min(minY, fy);
			maxY = Math.max(maxY, fy);
			minZ = Math.min(minZ, fz);
			maxZ = Math.max(maxZ, fz);
		}

		int cx = (minX + maxX) / 6;
		int cy = (minY + maxY) / 6;
		int cz = (minZ + maxZ) / 6;

		int size = Math.max(Math.max(
				Math.max(maxX / 3 - cx, minX / -3 - cx),
				Math.max(maxY / 3 - cy, minY / -3 - cy) * 2),
			Math.max(maxZ / 3 - cz, minZ / -3 - cz));

		int shift = 0;
		// 10 bits because we need a sign bit
		for (int v = size >> 10; v > 0; v >>= 1)
		{
			shift++;
		}

		int[] packedFaces = m.packedFaces = new int[(endpos - startpos) / ((3 * VERT_SIZE) >> 2)];
		int radius = 0;
		char bufferIdx = 0;
		for (int f = 0; f < faceCount; ++f)
		{
			if (color3[f] == -2 || transparencies[f] == 0)
			{
				continue;
			}

			int fx = (((int) (vertexX[indices1[f]] + vertexX[indices2[f]] + vertexX[indices3[f]]) / 3) - cx) >> shift;
			int fy = (((int) (vertexY[indices1[f]] + vertexY[indices2[f]] + vertexY[indices3[f]]) / 3) - cy) >> shift;
			int fz = (((int) (vertexZ[indices1[f]] + vertexZ[indices2[f]] + vertexZ[indices3[f]]) / 3) - cz) >> shift;

			radius = Math.max(radius, fx * fx + fy * fy + fz * fz);

			packedFaces[bufferIdx] = ((fx & ((1 << 11) - 1)) << 21)
				| ((fy & ((1 << 10) - 1)) << 11)
				| (fz & ((1 << 11) - 1));
			bufferIdx++;
		}

		assert radius >= 0;

		m.radius = 2 + (int) Math.sqrt(radius);

		assert packedFaces.length > 0;
		assert bufferIdx == packedFaces.length;

		alphaModels.add(m);
	}

	synchronized void addTempAlphaModel(int vao, int startpos, int endpos, int level, int x, int y, int z, int roofId)
	{
		AlphaModel m;
		synchronized (modelCache)
		{
			m = modelCache.poll();
		}
		if (m == null)
		{
			m = new AlphaModel();
		}
		m.id = -1;
		m.startpos = startpos;
		m.endpos = endpos;
		m.x = (short) x;
		m.y = (short) y;
		m.z = (short) z;
		m.vao = vao;
		m.rid = (short) roofId;
		m.level = (byte) level;
		m.lx = m.lz = m.ux = m.uz = -1;
		m.flags = 0;
		m.zofx = m.zofz = 0;
		alphaModels.add(m);
	}

	void removeTemp()
	{
		for (int i = alphaModels.size() - 1; i >= 0; --i)
		{
			AlphaModel m = alphaModels.get(i);
			if (m.isTemp() || (m.flags & AlphaModel.TEMP) != 0)
			{
				alphaModels.remove(i);
				m.packedFaces = null;
				modelCache.add(m);
			}
			m.flags &= ~AlphaModel.SKIP;
		}
	}

	// this needs to be larger than the max model alpha face count * 3
	private static final IntBuffer alphaElements = BufferUtils.createIntBuffer(MAX_VERTEX_COUNT * 3);

	private static final int STATIC = 1;
	private static final int TEMP = 2;
	private static final int STATIC_UNSORTED = 3;

	private static int lastDrawMode;
	private static int lastVao;
	private static int lastzx, lastzz;

	private static int elementBufferId;

	static void initBuffer()
	{
		elementBufferId = glGenBuffers();
	}

	static void freeBuffer()
	{
		glDeleteBuffers(elementBufferId);
		elementBufferId = 0;
	}

	static class AlphaModelComparator implements Comparator<AlphaModel>
	{
		int zx, zz;
		int cx, cy, cz;

		@Override
		public int compare(AlphaModel o1, AlphaModel o2)
		{
			return Integer.compare(z(o2), z(o1));
		}

		private int z(AlphaModel m)
		{
			final int mx = (m.x + ((zx - m.zofx) << 10));
			final int mz = (m.z + ((zz - m.zofz) << 10));
			return (mx - cx) * (mx - cx) +
				(m.y - cy) * (m.y - cy) +
				(mz - cz) * (mz - cz);
		}
	}

	private static final AlphaModelComparator alphaModelComparator = new AlphaModelComparator();

	void alphaSort(int zx, int zz, int cx, int cy, int cz)
	{
		alphaModelComparator.zx = zx;
		alphaModelComparator.zz = zz;
		alphaModelComparator.cx = cx;
		alphaModelComparator.cy = cy;
		alphaModelComparator.cz = cz;

		alphaModels.sort(alphaModelComparator);
	}

	void renderAlpha(ModelUploader mu, int zx, int zz, int cyaw, int cpitch, int minLevel, int currentLevel, int maxLevel, int level, Set<Integer> hiddenRoofIds, java.util.Map<Integer, RoofOpening.Opening> fadingRoofIds, boolean useStaticUnsorted)
	{
		drawOff.clear();
		drawEnd.clear();
		alphaElements.clear();
		lastDrawMode = lastVao = 0;
		lastzx = zx;
		lastzz = zz;
		RoofOpening.Opening currentOpening = null;

		int yawsin = Perspective.SINE14[cyaw];
		int yawcos = Perspective.COSINE14[cyaw];
		int pitchsin = Perspective.SINE14[cpitch];
		int pitchcos = Perspective.COSINE14[cpitch];
		for (int j = 0; j < alphaModels.size(); ++j) // NOPMD: ForLoopCanBeForeach
		{
			AlphaModel m = alphaModels.get(j);

			if ((m.flags & AlphaModel.SKIP) != 0 || m.level != level)
			{
				continue;
			}

			if (level < minLevel || level > maxLevel)
			{
				continue;
			}

			RoofOpening.Opening nextOpening = level > currentLevel ? fadingRoofIds.get((int) m.rid) : null;
			if (level > currentLevel && (nextOpening != null ? nextOpening.isFullyHidden() : hiddenRoofIds.contains((int) m.rid)))
			{
				continue;
			}
			if (nextOpening != currentOpening || lastVao != m.vao
				|| lastzx != (zx - m.zofx) || lastzz != (zz - m.zofz))
			{
				flush();
			}
			if (nextOpening != currentOpening)
			{
				currentOpening = nextOpening;
				glUniform1i(uniDitherRoof, currentOpening != null ? 1 : 0);
				if (currentOpening != null) applyRoofOpening(currentOpening);
			}

			lastVao = m.vao;
			lastzx = zx - m.zofx;
			lastzz = zz - m.zofz;

			if (m.isTemp())
			{
				// these are already sorted and so just requires a glMultiDrawArrays() from the active vao
				lastDrawMode = TEMP;
				pushRange(m.startpos, m.endpos);
				continue;
			}

			if (useStaticUnsorted)
			{
				lastDrawMode = STATIC_UNSORTED;
				pushRange(m.startpos, m.endpos);
				continue;
			}

			lastDrawMode = STATIC;

			final int radius = m.radius;
			int diameter = 1 + radius * 2;
			final int[] packedFaces = m.packedFaces;
			if (diameter >= MAX_DIAMETER)
			{
				continue;
			}

			Arrays.fill(mu.zsortHead, 0, diameter, (char) -1);
			Arrays.fill(mu.zsortTail, 0, diameter, (char) -1);

			for (char i = 0; i < packedFaces.length; ++i)
			{
				int pack = packedFaces[i];

				int x = pack >> 21;
				int y = (pack << 11) >> 22;
				int z = (pack << 21) >> 21;

				int t = z * yawcos - x * yawsin >> 16;
				int fz = y * pitchsin + t * pitchcos >> 16;
				fz += radius;

				assert fz >= 0 && fz < diameter : fz;

				if (mu.zsortTail[fz] == (char) -1)
				{
					mu.zsortHead[fz] = mu.zsortTail[fz] = i;
					mu.zsortNext[i] = (char) -1;
				}
				else
				{
					char lastFace = mu.zsortTail[fz];
					mu.zsortNext[lastFace] = i;
					mu.zsortNext[i] = (char) -1;
					mu.zsortTail[fz] = i;
				}
			}

			if (packedFaces.length * 3 > alphaElements.remaining())
			{
				if (packedFaces.length * 3 > alphaElements.capacity())
				{
					log.debug("Alpha model too large: {}", packedFaces.length);
					continue;
				}

				flush();
			}

			final int start = m.startpos / (VERT_SIZE >> 2); // ints to verts
			for (int i = diameter - 1; i >= 0; --i)
			{
				for (char face = mu.zsortHead[i]; face != (char) -1; face = mu.zsortNext[face])
				{
					int faceIdx = face * 3;
					faceIdx += start;
					alphaElements.put(faceIdx++);
					alphaElements.put(faceIdx++);
					alphaElements.put(faceIdx++);
				}
			}
		}

		flush();
		if (currentOpening != null)
		{
			glUniform1i(uniDitherRoof, 0);
		}
	}

	private void flush()
	{
		if (lastDrawMode == TEMP)
		{
			convertForDraw(VAO.VERT_SIZE);
			assert drawOff.limit() > 0;
			glUniform3i(uniBase, 0, 0, 0);
			glBindVertexArray(lastVao);
			SceneEffects.setDepthWrite(false);
			glMultiDrawArrays(GL_TRIANGLES, drawOff, drawEnd);
			SceneEffects.setDepthWrite(true);
			drawOff.clear();
			drawEnd.clear();
		}
		else if (lastDrawMode == STATIC)
		{
			alphaElements.flip();
			glUniform3i(uniBase, lastzx << 10, 0, lastzz << 10);
			glBindVertexArray(lastVao);
			glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, elementBufferId);
			glBufferData(GL_ELEMENT_ARRAY_BUFFER, alphaElements, GL_STREAM_DRAW);
			SceneEffects.setDepthWrite(false);
			glDrawElements(GL_TRIANGLES, alphaElements.limit(), GL_UNSIGNED_INT, 0L);
			SceneEffects.setDepthWrite(true);
			glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
			alphaElements.clear();
		}
		else if (lastDrawMode == STATIC_UNSORTED)
		{
			convertForDraw(VERT_SIZE);
			assert drawOff.limit() > 0;
			glUniform3i(uniBase, lastzx << 10, 0, lastzz << 10);
			glBindVertexArray(lastVao);
			SceneEffects.setDepthWrite(false);
			glMultiDrawArrays(GL_TRIANGLES, drawOff, drawEnd);
			SceneEffects.setDepthWrite(true);
			drawOff.clear();
			drawEnd.clear();
		}
	}

	void multizoneLocs(Scene scene, int zx, int zz, int cx, int cz, Zone[][] zones)
	{
		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? GraphicsModPlugin.SCENE_OFFSET >> 3 : 0;
		for (int i = 0; i < alphaModels.size(); ++i) // NOPMD: ForLoopCanBeForeach
		{
			AlphaModel m = alphaModels.get(i);
			if (m.lx == -1)
			{
				continue;
			}

			// calculate which zone this model should be drawn from
			// TODO fix for boats
			int max = Integer.MAX_VALUE;
			int closestZoneX = -50, closestZoneZ = -50;
			for (int x = m.lx >> 3; x <= m.ux >> 3; ++x)
			{
				for (int z = m.lz >> 3; z <= m.uz >> 3; ++z)
				{
					int centerX = (zx - m.zofx + x) * 8 + 4 << 7;
					int centerZ = (zz - m.zofz + z) * 8 + 4 << 7;
					int distance = (centerX - cx) * (centerX - cx) +
						(centerZ - cz) * (centerZ - cz);
					if (distance < max)
					{
						max = distance;
						closestZoneX = centerX >> 10;
						closestZoneZ = centerZ >> 10;
					}
				}
			}
			assert closestZoneX != -50;
			if (closestZoneX != zx || closestZoneZ != zz)
			{
				assert (m.flags & AlphaModel.TEMP) == 0;

				assert closestZoneX + offset >= 0 : closestZoneX;
				assert closestZoneX + offset < zones.length : closestZoneX;
				assert closestZoneZ + offset >= 0 : closestZoneZ;
				assert closestZoneZ + offset < zones[0].length : closestZoneZ;

				Zone z = zones[closestZoneX + offset][closestZoneZ + offset];
				assert z != null;
				assert z != this;

				AlphaModel m2 = modelCache.poll();
				if (m2 == null)
				{
					m2 = new AlphaModel();
				}
				m2.id = m.id;
				m2.startpos = m.startpos;
				m2.endpos = m.endpos;
				m2.x = m.x;
				m2.y = m.y;
				m2.z = m.z;
				m2.vao = m.vao;
				m2.rid = m.rid;
				m2.level = m.level;
				m2.lx = m.lx;
				m2.lz = m.lz;
				m2.ux = m.ux;
				m2.uz = m.uz;
				m2.zofx = (byte) (closestZoneX - zx);
				m2.zofz = (byte) (closestZoneZ - zz);

				m2.packedFaces = m.packedFaces;
				m2.radius = m.radius;

				m2.flags = AlphaModel.TEMP;
				m.flags |= AlphaModel.SKIP;

				z.alphaModels.add(m2);
			}
		}
	}
}
