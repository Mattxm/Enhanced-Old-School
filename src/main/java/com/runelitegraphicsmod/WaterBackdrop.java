package com.runelitegraphicsmod;

import net.runelite.client.plugins.gpu.Mat4;
import static org.lwjgl.opengl.GL33C.*;

final class WaterBackdrop
{
	private int framebuffer, color, surface;
	private int waterFramebuffer, waterDepth;
	private boolean unavailable;
	private float[] projection;
	private int viewportX, viewportY, viewportWidth, viewportHeight;
	private int left, bottom, right, top;
	private int copyLeft, copyBottom, copyRight, copyTop;
	private final int[] regions = new int[16];
	private final int[] copyRegions = new int[16];
	private int copyRegionCount;
	private boolean fullCapture;
	private final float[] clipX = new float[8];
	private final float[] clipY = new float[8];
	private final float[] clipW = new float[8];
	private final float[] nearDistance = new float[8];
	private float minX, minY, maxX, maxY;

	void setProjection(float[] projection, int x, int y, int width, int height)
	{
		this.projection = projection;
		viewportX = x;
		viewportY = y;
		viewportWidth = width;
		viewportHeight = height;
	}

	void transformProjection(float[] entityProjection, float[] target)
	{
		if (projection == null) return;
		System.arraycopy(projection, 0, target, 0, target.length);
		Mat4.mul(target, entityProjection);
	}

	boolean includeWater(int[] bounds, int baseX, int baseZ, float[] entityClipProjection)
	{
		if (projection == null)
		{
			fullCapture = true;
			return true;
		}
		float[] matrix = entityClipProjection == null ? projection : entityClipProjection;
		int outside = 31;
		int insideNear = 0;
		boolean invalidProjection = false;
		minX = minY = Float.POSITIVE_INFINITY;
		maxX = maxY = Float.NEGATIVE_INFINITY;
		for (int i = 0; i < 8; i++)
		{
			float x = baseX + bounds[(i & 1) == 0 ? 0 : 3];
			float y = bounds[(i & 2) == 0 ? 1 : 4];
			float z = baseZ + bounds[(i & 4) == 0 ? 2 : 5];
			float w = clipW[i] = matrix[3] * x + matrix[7] * y + matrix[11] * z + matrix[15];
			float cx = clipX[i] = matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12];
			float cy = clipY[i] = matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13];
			float cz = matrix[2] * x + matrix[6] * y + matrix[10] * z + matrix[14];
			// RuneLite uses reversed depth, so z = w is the near clip plane in both GL modes.
			float distance = nearDistance[i] = w - cz;
			int cornerOutside = 0;
			if (cx < -w - 0.01f) cornerOutside |= 1;
			if (cx > w + 0.01f) cornerOutside |= 2;
			if (cy < -w - 0.01f) cornerOutside |= 4;
			if (cy > w + 0.01f) cornerOutside |= 8;
			if (distance < 0)
			{
				cornerOutside |= 16;
			}
			else
			{
				insideNear |= 1 << i;
				if (w <= 0) invalidProjection = true;
				else if (!fullCapture) includeProjectedPoint(cx, cy, w);
			}
			outside &= cornerOutside;
		}
		if (outside != 0) return false;
		if (invalidProjection) fullCapture = true;
		if (fullCapture) return true;

		if (insideNear != 0xff)
		{
			// A clipped box also has a vertex at each edge that crosses the near plane.
			for (int i = 0; i < 8; i++)
			{
				if ((insideNear & 1 << i) == 0) continue;
				for (int axis = 1; axis <= 4; axis <<= 1)
				{
					int other = i ^ axis;
					if ((insideNear & 1 << other) != 0) continue;
					float t = nearDistance[i] / (nearDistance[i] - nearDistance[other]);
					float w = clipW[i] + t * (clipW[other] - clipW[i]);
					if (w <= 0)
					{
						fullCapture = true;
						return true;
					}
					includeProjectedPoint(
						clipX[i] + t * (clipX[other] - clipX[i]),
						clipY[i] + t * (clipY[other] - clipY[i]), w);
				}
			}
		}
		if (minX > 1 || maxX < -1 || minY > 1 || maxY < -1) return false;
		includeProjectedBounds();
		return true;
	}

	private void includeProjectedBounds()
	{
		int x1 = viewportX + (int) Math.floor((Math.max(-1f, minX) + 1f) * 0.5f * viewportWidth);
		int y1 = viewportY + (int) Math.floor((Math.max(-1f, minY) + 1f) * 0.5f * viewportHeight);
		int x2 = viewportX + (int) Math.ceil((Math.min(1f, maxX) + 1f) * 0.5f * viewportWidth);
		int y2 = viewportY + (int) Math.ceil((Math.min(1f, maxY) + 1f) * 0.5f * viewportHeight);
		left = Math.min(left, x1);
		bottom = Math.min(bottom, y1);
		right = Math.max(right, x2);
		top = Math.max(top, y2);
		int midX = viewportX + viewportWidth / 2;
		int midY = viewportY + viewportHeight / 2;
		for (int i = 0; i < 4; i++)
		{
			int rx1 = Math.max(x1, (i & 1) == 0 ? viewportX : midX);
			int ry1 = Math.max(y1, (i & 2) == 0 ? viewportY : midY);
			int rx2 = Math.min(x2, (i & 1) == 0 ? midX : viewportX + viewportWidth);
			int ry2 = Math.min(y2, (i & 2) == 0 ? midY : viewportY + viewportHeight);
			if (rx1 >= rx2 || ry1 >= ry2) continue;
			int index = i * 4;
			regions[index] = Math.min(regions[index], rx1);
			regions[index + 1] = Math.min(regions[index + 1], ry1);
			regions[index + 2] = Math.max(regions[index + 2], rx2);
			regions[index + 3] = Math.max(regions[index + 3], ry2);
		}
	}

	private void includeProjectedPoint(float x, float y, float w)
	{
		x /= w;
		y /= w;
		minX = Math.min(minX, x);
		minY = Math.min(minY, y);
		maxX = Math.max(maxX, x);
		maxY = Math.max(maxY, y);
	}

	boolean prepare(int width, int height, int samples, int defaultFramebuffer, int sceneColor, int sceneSurface,
		int sceneSurfaceTexture)
	{
		if (framebuffer != 0 || unavailable)
		{
			return !unavailable;
		}
		color = createTexture(GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE, width, height);
		surface = createTexture(GL_R32UI, GL_RED_INTEGER, GL_UNSIGNED_INT, width, height);
		framebuffer = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, surface, 0);
		int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		// Water shares the scene's color attachments and uses a separate depth buffer.
		waterFramebuffer = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, waterFramebuffer);
		waterDepth = createDepthBuffer(width, height, samples);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, sceneColor);
		if (sceneSurfaceTexture != 0)
		{
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, sceneSurfaceTexture, 0);
		}
		else
		{
			glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_RENDERBUFFER, sceneSurface);
		}
		glDrawBuffers(new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1});
		int waterStatus = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		glBindRenderbuffer(GL_RENDERBUFFER, 0);
		glBindFramebuffer(GL_FRAMEBUFFER, defaultFramebuffer);
		if (status != GL_FRAMEBUFFER_COMPLETE || waterStatus != GL_FRAMEBUFFER_COMPLETE)
		{
			free();
			unavailable = true;
		}
		return !unavailable;
	}

	void capture(int scene, int width, int height, int defaultFramebuffer, boolean captureColor, boolean contactShallows)
	{
		unbind();
		// Leave room for shoreline samples beyond the projected water bounds.
		calculateCopyRegions(width, height, contactShallows ? 26 : 14);

		glBindFramebuffer(GL_READ_FRAMEBUFFER, scene);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, waterFramebuffer);
		blitWaterArea(GL_DEPTH_BUFFER_BIT);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
		if (captureColor)
		{
			glDrawBuffer(GL_COLOR_ATTACHMENT0);
			blitWaterArea(GL_COLOR_BUFFER_BIT);
		}
		glReadBuffer(GL_COLOR_ATTACHMENT1);
		glDrawBuffer(GL_COLOR_ATTACHMENT1);
		blitWaterArea(GL_COLOR_BUFFER_BIT);
		glReadBuffer(GL_COLOR_ATTACHMENT0);
		glBindFramebuffer(GL_READ_FRAMEBUFFER, defaultFramebuffer);
	}

	long calculateCopyRegions(int width, int height, int padding)
	{
		copyLeft = fullCapture ? 0 : Math.max(0, Math.min(width, left) - padding);
		copyBottom = fullCapture ? 0 : Math.max(0, Math.min(height, bottom) - padding);
		copyRight = fullCapture ? width : Math.min(width, Math.max(0, right) + padding);
		copyTop = fullCapture ? height : Math.min(height, Math.max(0, top) + padding);
		long singleArea = (long) (copyRight - copyLeft) * (copyTop - copyBottom);
		long regionArea = 0;
		copyRegionCount = 0;
		if (!fullCapture)
		{
			for (int i = 0; i < 4; i++)
			{
				int index = i * 4;
				if (regions[index] >= regions[index + 2] || regions[index + 1] >= regions[index + 3]) continue;
				int out = copyRegionCount++ * 4;
				copyRegions[out] = Math.max(0, regions[index] - padding);
				copyRegions[out + 1] = Math.max(0, regions[index + 1] - padding);
				copyRegions[out + 2] = Math.min(width, regions[index + 2] + padding);
				copyRegions[out + 3] = Math.min(height, regions[index + 3] + padding);
				regionArea += (long) (copyRegions[out + 2] - copyRegions[out]) * (copyRegions[out + 3] - copyRegions[out + 1]);
			}
		}
		if (copyRegionCount == 0 || regionArea * 5 >= singleArea * 4)
		{
			copyRegionCount = 1;
			copyRegions[0] = copyLeft;
			copyRegions[1] = copyBottom;
			copyRegions[2] = copyRight;
			copyRegions[3] = copyTop;
			regionArea = singleArea;
		}
		return regionArea;
	}

	private void blitWaterArea(int mask)
	{
		for (int i = 0; i < copyRegionCount; i++)
		{
			int index = i * 4;
			int x1 = copyRegions[index], y1 = copyRegions[index + 1];
			int x2 = copyRegions[index + 2], y2 = copyRegions[index + 3];
			glBlitFramebuffer(x1, y1, x2, y2, x1, y1, x2, y2, mask, GL_NEAREST);
		}
	}

	void bindForWater()
	{
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, waterFramebuffer);
		bindTextures(color, surface);
	}

	void prepareAlpha(int scene, int defaultFramebuffer, int copyBoundsUniform, int copyCountUniform)
	{
		unbind();
		// Save water depth for transmission, then switch back to the original scene depth.
		glBindFramebuffer(GL_READ_FRAMEBUFFER, scene);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
		glReadBuffer(GL_COLOR_ATTACHMENT1);
		glDrawBuffer(GL_COLOR_ATTACHMENT1);
		blitWaterArea(GL_COLOR_BUFFER_BIT);
		glReadBuffer(GL_COLOR_ATTACHMENT0);
		glDrawBuffer(GL_COLOR_ATTACHMENT0);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, scene);
		glBindFramebuffer(GL_READ_FRAMEBUFFER, defaultFramebuffer);
		bindTextures(0, surface);
		glUniform4iv(copyBoundsUniform, copyRegions);
		glUniform1i(copyCountUniform, copyRegionCount);
	}

	void unbind()
	{
		bindTextures(0, 0);
	}

	void beginFrame()
	{
		projection = null;
		left = bottom = Integer.MAX_VALUE;
		right = top = Integer.MIN_VALUE;
		fullCapture = false;
		for (int i = 0; i < 4; i++)
		{
			int index = i * 4;
			regions[index] = regions[index + 1] = Integer.MAX_VALUE;
			regions[index + 2] = regions[index + 3] = Integer.MIN_VALUE;
		}
	}

	void free()
	{
		glDeleteFramebuffers(framebuffer);
		glDeleteFramebuffers(waterFramebuffer);
		glDeleteRenderbuffers(waterDepth);
		glDeleteTextures(color);
		glDeleteTextures(surface);
		framebuffer = color = surface = waterFramebuffer = waterDepth = 0;
		unavailable = false;
	}

	private static void bindTextures(int color, int surface)
	{
		glActiveTexture(GL_TEXTURE2);
		glBindTexture(GL_TEXTURE_2D, color);
		glActiveTexture(GL_TEXTURE3);
		glBindTexture(GL_TEXTURE_2D, surface);
		glActiveTexture(GL_TEXTURE0);
	}

	private static int createTexture(int format, int channels, int type, int width, int height)
	{
		int texture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D, texture);
		glTexImage2D(GL_TEXTURE_2D, 0, format, width, height, 0, channels, type, 0L);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
		glBindTexture(GL_TEXTURE_2D, 0);
		return texture;
	}

	private static int createDepthBuffer(int width, int height, int samples)
	{
		int depth = glGenRenderbuffers();
		glBindRenderbuffer(GL_RENDERBUFFER, depth);
		glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_DEPTH_COMPONENT32F, width, height);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
		return depth;
	}
}
