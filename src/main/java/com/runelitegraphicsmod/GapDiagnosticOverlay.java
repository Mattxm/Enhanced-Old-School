package com.runelitegraphicsmod;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.inject.Inject;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.Perspective;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/** One-shot, user-labelled terrain samples. No scene traversal occurs during rendering. */
@Slf4j
final class GapDiagnosticOverlay extends Overlay
{
	private static final int HIDDEN = 12345678;
	private final Client client;
	private volatile Sample selected;
	private volatile Scene capturedScene;
	private volatile int generation;
	private JFrame window;

	@Inject
	private GapDiagnosticOverlay(Client client)
	{
		this.client = client;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	void capture()
	{
		clear();
		WorldView view = client.getTopLevelWorldView();
		if (view == null || view.getScene() == null || client.getLocalPlayer() == null) return;
		LocalPoint player = client.getLocalPlayer().getLocalLocation();
		if (player == null) return;
		Scene scene = view.getScene();
		capturedScene = scene;
		int plane = view.getPlane(), offset = GraphicsModPlugin.SCENE_OFFSET;
		Tile[][] tiles = scene.getExtendedTiles()[plane];
		List<Sample> samples = new ArrayList<>();
		for (int dx = -10; dx <= 10; dx++) for (int dy = -10; dy <= 10; dy++)
		{
			if (dx * dx + dy * dy > 100) continue;
			int x = player.getSceneX() + dx, y = player.getSceneY() + dy;
			int ex = x + offset, ey = y + offset;
			if (ex < 1 || ex >= tiles.length - 1 || ey < 1 || ey >= tiles[ex].length - 1) continue;
			Tile tile = tiles[ex][ey];
			String reason = reason(tile);
			if (reason == null) continue;
			LocalPoint local = LocalPoint.fromScene(x, y);
			WorldPoint world = WorldPoint.fromLocalInstance(scene, local, plane);
			StringBuilder detail = new StringBuilder("world=").append(world).append(" scene=").append(x).append(',').append(y)
				.append(" plane=").append(plane).append(" reason=").append(reason)
				.append(" overlay=").append(scene.getOverlayIds()[plane][ex][ey])
				.append(" heights=").append(scene.getTileHeights()[plane][ex][ey]).append(',')
				.append(scene.getTileHeights()[plane][ex + 1][ey]).append(',')
				.append(scene.getTileHeights()[plane][ex][ey + 1]).append(',')
				.append(scene.getTileHeights()[plane][ex + 1][ey + 1]);
			for (int ox = -1; ox <= 1; ox++) for (int oy = -1; oy <= 1; oy++)
			{
				Tile neighbor = tiles[ex + ox][ey + oy];
				if (neighbor == null) { detail.append(" | tileOffset=").append(ox).append(',').append(oy).append(" null"); continue; }
				detail.append(" | tileOffset=").append(ox).append(',').append(oy)
					.append(" terrain=").append(reason(neighbor) == null ? "visible" : reason(neighbor));
				appendObject(detail, neighbor.getWallObject(), ox, oy, "wall");
				appendObject(detail, neighbor.getDecorativeObject(), ox, oy, "decorative");
				appendObject(detail, neighbor.getGroundObject(), ox, oy, "ground");
				for (GameObject object : neighbor.getGameObjects()) appendObject(detail, object, ox, oy, "game");
			}
			samples.add(new Sample(local, world, dx * dx + dy * dy, detail.toString()));
		}
		samples.sort(Comparator.comparingInt(s -> s.distance));
		int current = generation;
		SwingUtilities.invokeLater(() -> show(samples, current));
	}

	private static String reason(Tile tile)
	{
		if (tile == null) return "null tile";
		if (tile.getSceneTilePaint() != null && tile.getSceneTilePaint().getNeColor() != HIDDEN) return null;
		if (tile.getSceneTileModel() != null)
		{
			for (int color : tile.getSceneTileModel().getTriangleColorA()) if (color == HIDDEN) return "hidden model face shape=" + tile.getSceneTileModel().getShape();
			return null;
		}
		return tile.getSceneTilePaint() == null ? "no terrain" : "hidden paint";
	}

	private static void appendObject(StringBuilder out, TileObject object, int dx, int dy, String kind)
	{
		if (object != null) out.append(" | ").append(kind).append(" id=").append(object.getId())
			.append(" tileOffset=").append(dx).append(',').append(dy).append(" world=").append(object.getWorldLocation());
	}

	private void show(List<Sample> samples, int current)
	{
		if (current != generation) return;
		window = new JFrame("Ground hole review");
		window.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
		JLabel label = new JLabel();
		JPanel panel = new JPanel();
		JButton yes = new JButton("Needs patch"), no = new JButton("Not a hole"), skip = new JButton("Skip");
		panel.add(label); panel.add(yes); panel.add(no); panel.add(skip);
		window.add(panel);
		final int[] index = {0};
		Runnable next = () -> {
			if (current != generation || index[0] >= samples.size()) { selected = null; window.dispose(); return; }
			selected = samples.get(index[0]);
			label.setText("Candidate " + (index[0] + 1) + "/" + samples.size() + " at " + selected.world + " — patch this?");
			window.pack();
		};
		java.util.function.Consumer<String> answer = result -> {
			if (current != generation || selected == null) return;
			log.debug("Ground hole review answer={} {}", result, selected.detail);
			index[0]++; next.run();
		};
		yes.addActionListener(e -> answer.accept("PATCH"));
		no.addActionListener(e -> answer.accept("NO"));
		skip.addActionListener(e -> answer.accept("SKIP"));
		window.addWindowListener(new java.awt.event.WindowAdapter() { @Override public void windowClosed(java.awt.event.WindowEvent e) { if (current == generation) selected = null; } });
		if (samples.isEmpty()) { label.setText("No nearby terrain candidates found."); window.pack(); }
		else next.run();
		window.setVisible(true);
	}

	void clear()
	{
		generation++;
		selected = null;
		capturedScene = null;
		SwingUtilities.invokeLater(() -> { if (window != null) { window.dispose(); window = null; } });
	}

	@Override public Dimension render(Graphics2D graphics)
	{
		Sample sample = selected;
		if (sample == null || client.getTopLevelWorldView() == null || client.getTopLevelWorldView().getScene() != capturedScene || !sample.world.equals(WorldPoint.fromLocalInstance(capturedScene, sample.local, client.getTopLevelWorldView().getPlane()))) return null;
		Polygon polygon = Perspective.getCanvasTilePoly(client, sample.local);
		if (polygon != null)
		{
			graphics.setColor(new Color(255, 30, 180, 80)); graphics.fill(polygon);
			graphics.setColor(Color.MAGENTA); graphics.setStroke(new BasicStroke(3)); graphics.draw(polygon);
		}
		return null;
	}

	private static final class Sample
	{
		final LocalPoint local; final WorldPoint world; final int distance; final String detail;
		Sample(LocalPoint local, WorldPoint world, int distance, String detail) { this.local = local; this.world = world; this.distance = distance; this.detail = detail; }
	}
}
