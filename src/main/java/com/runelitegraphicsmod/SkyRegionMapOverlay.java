package com.runelitegraphicsmod;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Polygon;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.worldmap.WorldMap;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/** Debug view of the original sky-color bounds, in matching priority order. */
final class SkyRegionMapOverlay extends Overlay
{
	private final Client client;
	private final GraphicsModConfig config;
	private final SkyColorEditor editor;
	private final MouseManager mouseManager;
	private volatile MapProjection projection;
	private volatile SkyColorEditor.Entry dragged;
	private int vertex;
	private boolean captured;
	private Polygon original;
	private volatile Polygon dragPreview;

	private final MouseAdapter editorMouse = new MouseAdapter()
	{
		@Override public MouseEvent mousePressed(MouseEvent event)
		{
			MapProjection map = projection;
			if (!(BuildInfo.DEVELOPER_TOOLS && config.skyRegionsDebug()) || map == null
				|| System.nanoTime() - map.capturedAt > 250_000_000L || !event.isAltDown()
				|| event.getButton() != MouseEvent.BUTTON1 || !map.viewport.contains(event.getPoint())) return event;
			{
				double best = 81;
				for (SkyColorEditor.Entry entry : editor.climateEntries())
				{
					if (!map.shows(entry)) continue;
					Polygon shape = entry.shape;
					for (int i = 0; i < shape.npoints; i++)
					{
						double distance = java.awt.Point.distanceSq(event.getX(), event.getY(),
							map.x(shape.xpoints[i]), map.y(shape.ypoints[i]));
						if (distance >= best) continue;
						best = distance;
						dragged = entry;
						original = shape;
						vertex = i;
					}
				}
				captured = dragged != null;
			}
			if (captured) event.consume();
			return event;
		}

		@Override public MouseEvent mouseDragged(MouseEvent event)
		{
			if (!captured) return event;
			event.consume();
			MapProjection map = projection;
			if (dragged == null || map == null || !map.viewport.contains(event.getPoint())) return event;
			java.awt.Point world = map.worldPoint(event.getX(), event.getY());
			Polygon shape = new Polygon(original.xpoints, original.ypoints, original.npoints);
			shape.xpoints[vertex] = world.x;
			shape.ypoints[vertex] = world.y;
			dragPreview = shape;
			return event;
		}

		@Override public MouseEvent mouseReleased(MouseEvent event)
		{
			if (!captured || event.getButton() != MouseEvent.BUTTON1) return event;
			event.consume();
			Polygon shape = dragPreview;
			if (dragged != null && shape != null && (BuildInfo.DEVELOPER_TOOLS && config.skyRegionsDebug())
				&& SkyColorEditor.validShape(shape))
			{
				editor.replaceShape(dragged, shape);
			}
			resetDrag();
			return event;
		}

		@Override public MouseEvent mouseClicked(MouseEvent event)
		{
			MapProjection map = projection;
			if (map != null && (BuildInfo.DEVELOPER_TOOLS && config.skyRegionsDebug()) && event.isAltDown()
				&& event.getButton() == MouseEvent.BUTTON1 && map.viewport.contains(event.getPoint())
				&& System.nanoTime() - map.capturedAt <= 250_000_000L) event.consume();
			return event;
		}
	};

	private void resetDrag()
	{
		captured = false;
		dragPreview = null;
		dragged = null;
		original = null;
	}

	void start() { mouseManager.registerMouseListener(editorMouse); }

	void stop()
	{
		mouseManager.unregisterMouseListener(editorMouse);
		projection = null;
		resetDrag();
	}

	@Inject
	SkyRegionMapOverlay(Client client, GraphicsModConfig config, SkyColorEditor editor, MouseManager mouseManager)
	{
		this.client = client;
		this.config = config;
		this.editor = editor;
		this.mouseManager = mouseManager;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.MANUAL);
		setPriority(0.75f);
		drawAfterInterface(InterfaceID.WORLDMAP);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!(BuildInfo.DEVELOPER_TOOLS && config.skyRegionsDebug())) return null;
		Widget widget = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		WorldMap map = client.getWorldMap();
		if (widget == null || widget.isHidden() || map == null || map.getWorldMapPosition() == null
			|| map.getWorldMapZoom() <= 0) return null;
		Rectangle viewport = widget.getBounds();
		if (viewport.width <= 0 || viewport.height <= 0) return null;
		Point center = map.getWorldMapPosition();
		float zoom = map.getWorldMapZoom();
		int widthTiles = (int) Math.ceil(viewport.width / (double) zoom);
		int heightTiles = (int) Math.ceil(viewport.height / (double) zoom);
		int left = center.getX() - widthTiles / 2;
		int bottom = center.getY() - heightTiles / 2;
		Point mouse = client.getMouseCanvasPosition();
		boolean surfaceAtlas = map.getWorldMapData() != null
			&& map.getWorldMapData().surfaceContainsPosition(3222, 3218);
		MapProjection projected = new MapProjection(viewport, zoom, left, bottom, surfaceAtlas, client.getPlane());
		projection = projected;
		drawClimate(graphics, projected, mouse);
		return null;
	}

	private void drawClimate(Graphics2D graphics, MapProjection map, Point mouse)
	{
		List<SkyColorEditor.Entry> entries = editor.climateEntries();
		WorldPoint world = null;
		if (mouse != null && map.viewport.contains(mouse.getX(), mouse.getY()))
		{
			java.awt.Point point = map.worldPoint(mouse.getX(), mouse.getY());
			world = new WorldPoint(point.x, point.y, map.plane);
		}
		SkyColorEditor.Entry winner = world == null ? null : editor.mapClimateAt(entries, world, map.surfaceAtlas);
		if (world != null && (winner == null || winner.shape == null) && !map.surfaceAtlas)
		{
			// A dungeon map can be inspected from a different floor or location.
			for (int plane = 0; plane < 4; plane++)
			{
				if (plane == map.plane) continue;
				WorldPoint otherFloor = new WorldPoint(world.getX(), world.getY(), plane);
				SkyColorEditor.Entry candidate = editor.mapClimateAt(entries, otherFloor, false);
				if (candidate == null || candidate.shape == null || !map.shows(candidate)) continue;
				world = otherFloor;
				winner = candidate;
				break;
			}
		}
		Graphics2D g = (Graphics2D) graphics.create();
		try
		{
			g.clip(map.viewport);
			g.setStroke(new BasicStroke(1.5f));
			for (int i = entries.size() - 1; i >= 0; i--)
			{
				SkyColorEditor.Entry entry = entries.get(i);
				if (!map.shows(entry)) continue;
				Polygon preview = dragPreview;
				Polygon shape = entry == dragged && preview != null ? preview : entry.shape;
				Path2D path = new Path2D.Double();
				path.moveTo(map.x(shape.xpoints[0]), map.y(shape.ypoints[0]));
				for (int j = 1; j < shape.npoints; j++) path.lineTo(map.x(shape.xpoints[j]), map.y(shape.ypoints[j]));
				path.closePath();
				if (!path.getBounds2D().intersects(map.viewport)) continue;
				int rgb = entry.effectiveColor();
				g.setColor(new Color(0x45000000 | rgb, true));
				g.fill(path);
				g.setColor(entry == winner ? Color.CYAN
					: editor.isCurrent(entry) ? Color.YELLOW : new Color(0xcce8f2ff, true));
				g.draw(path);
				for (int j = 0; j < shape.npoints; j++)
					g.fillOval((int) map.x(shape.xpoints[j]) - 2, (int) map.y(shape.ypoints[j]) - 2, 5, 5);
			}
			if (winner != null)
			{
				drawClimatePriority(g, map, world, entries, winner);
			}
		}
		finally
		{
			g.dispose();
		}
	}

	private static void drawClimatePriority(Graphics2D g, MapProjection map, WorldPoint world,
		List<SkyColorEditor.Entry> entries, SkyColorEditor.Entry winner)
	{
		int rank = entries.indexOf(winner) + 1;
		List<String> lines = new java.util.ArrayList<>();
		String priority = rank == 0 ? "Fallback" : "Wins (#" + rank + ")";
		lines.add(priority + "  " + winner.name + String.format("  #%06X", winner.effectiveColor()));
		for (int i = rank; rank > 0 && i < entries.size(); i++)
		{
			SkyColorEditor.Entry lower = entries.get(i);
			if (lower.underground == winner.underground && map.shows(lower) && lower.contains(world))
			{
				lines.add("Below (#" + (i + 1) + ")  " + lower.name);
			}
		}
		int x = map.viewport.x + 8, y = map.viewport.y + 8;
		var metrics = g.getFontMetrics();
		int width = 0;
		for (String line : lines) width = Math.max(width, metrics.stringWidth(line));
		g.setColor(new Color(0xd9000000, true));
		g.fillRect(x, y, width + 12, metrics.getHeight() * lines.size() + 6);
		for (int i = 0; i < lines.size(); i++)
		{
			g.setColor(i == 0 ? Color.CYAN : Color.LIGHT_GRAY);
			g.drawString(lines.get(i), x + 6, y + 3 + metrics.getAscent() + i * metrics.getHeight());
		}
	}

	private static final class MapProjection
	{
		final Rectangle viewport;
		final float zoom;
		final int left, bottom, plane;
		final boolean surfaceAtlas;
		final long capturedAt = System.nanoTime();

		MapProjection(Rectangle viewport, float zoom, int left, int bottom, boolean surfaceAtlas, int plane)
		{
			this.viewport = viewport;
			this.zoom = zoom;
			this.left = left;
			this.bottom = bottom;
			this.surfaceAtlas = surfaceAtlas;
			this.plane = plane;
		}

		boolean shows(SkyColorEditor.Entry entry)
		{
			return surfaceAtlas ? !entry.underground && !entry.offMapSurface
				: entry.underground || entry.offMapSurface;
		}

		double x(int world) { return viewport.x + (world - left) * zoom; }
		double y(int world) { return viewport.y + viewport.height - (world - bottom) * zoom; }

		java.awt.Point worldPoint(int x, int y)
		{
			return new java.awt.Point(left + Math.round((x - viewport.x) / zoom),
				bottom + Math.round((viewport.y + viewport.height - y) / zoom));
		}
	}

}
