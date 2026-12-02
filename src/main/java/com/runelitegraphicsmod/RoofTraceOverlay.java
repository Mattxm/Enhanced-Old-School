package com.runelitegraphicsmod;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

final class RoofTraceOverlay extends Overlay
{
	private final Client client;
	private final GraphicsModConfig config;
	private float[] cameraTrace;
	private float[] hoverTrace;
	private int cameraRadius;

	@Inject
	private RoofTraceOverlay(Client client, GraphicsModConfig config)
	{
		this.client = client;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	void update(boolean cameraActive, float cameraX, float cameraHeight, float cameraY,
		LocalPoint player, float playerHeight, LocalPoint hovered, float hoverHeight, float[] hoverRayTarget, int radius)
	{
		if (!(BuildInfo.DEVELOPER_TOOLS && config.debugRoofTarget()) && !(BuildInfo.DEVELOPER_TOOLS && config.debugRoofTraces()))
		{
			clear();
			return;
		}
		cameraTrace = cameraActive && player != null
			? new float[]{cameraX, cameraY, cameraHeight, player.getX(), player.getY(), playerHeight} : null;
		hoverTrace = hoverRayTarget != null
			? new float[]{client.getCameraFpX(), client.getCameraFpY(), client.getCameraFpZ(), hoverRayTarget[0], hoverRayTarget[2], hoverRayTarget[1]}
			: hovered != null ? new float[]{cameraX, cameraY, cameraHeight, hovered.getX(), hovered.getY(), hoverHeight} : null;
		cameraRadius = radius;
	}

	void clear()
	{
		cameraTrace = null;
		hoverTrace = null;
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		graphics.setStroke(new BasicStroke(2f));
		if ((BuildInfo.DEVELOPER_TOOLS && config.debugRoofTraces()))
		{
			drawTrace(graphics, cameraTrace, Color.CYAN, "Camera");
			drawCameraRadius(graphics);
			drawTrace(graphics, hoverTrace, Color.ORANGE, "Hover");
		}
		if ((BuildInfo.DEVELOPER_TOOLS && config.debugRoofTarget()) && cameraTrace != null)
		{
			Point point = project(cameraTrace[3], cameraTrace[4], cameraTrace[5]);
			if (point != null)
			{
				graphics.setColor(Color.CYAN);
				graphics.drawOval(point.getX() - 6, point.getY() - 6, 12, 12);
				graphics.drawString("Camera target", point.getX() + 8, point.getY() - 8);
			}
		}
		return null;
	}

	private void drawCameraRadius(Graphics2D graphics)
	{
		if (cameraTrace == null || cameraRadius == 0) return;
		graphics.setColor(Color.CYAN);
		float dx = cameraTrace[3] - cameraTrace[0];
		float dy = cameraTrace[4] - cameraTrace[1];
		float distance = (float) Math.hypot(dx, dy);
		if (distance == 0f) return;
		for (int sample = 1; sample < 10; sample++)
		{
			float t = sample / 10f;
			float radius = RoofOpening.traceWidth(cameraRadius, distance * (1f - t));
			float x = cameraTrace[0] + dx * t;
			float y = cameraTrace[1] + dy * t;
			float height = cameraTrace[2] + (cameraTrace[5] - cameraTrace[2]) * t;
			float sideX = -dy / distance * radius;
			float sideY = dx / distance * radius;
			Point left = project(x + sideX, y + sideY, height);
			Point right = project(x - sideX, y - sideY, height);
			if (left != null && right != null)
			{
				graphics.fillOval(left.getX() - 2, left.getY() - 2, 4, 4);
				graphics.fillOval(right.getX() - 2, right.getY() - 2, 4, 4);
			}
		}
	}

	private void drawTrace(Graphics2D graphics, float[] trace, Color color, String label)
	{
		if (trace == null) return;
		graphics.setColor(color);
		// Points lie directly on the trace, so the overlay does not suggest a vertical probe.
		for (int i = 1; i <= 10; i++)
		{
			float t = i / 10f;
			float x = trace[0] + (trace[3] - trace[0]) * t;
			float y = trace[1] + (trace[4] - trace[1]) * t;
			float height = trace[2] + (trace[5] - trace[2]) * t;
			Point point = project(x, y, height);
			if (point != null) graphics.fillOval(point.getX() - 2, point.getY() - 2, 4, 4);
		}
		Point end = project(trace[3], trace[4], trace[5]);
		if (end != null)
		{
			graphics.fillOval(end.getX() - 3, end.getY() - 3, 6, 6);
			graphics.drawString(label, end.getX() + 8, end.getY() + 14);
		}
	}

	private Point project(float x, float y, float height)
	{
		return Perspective.localToCanvas(client, Math.round(x), Math.round(y), Math.round(height));
	}
}
