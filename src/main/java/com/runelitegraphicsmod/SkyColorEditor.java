package com.runelitegraphicsmod;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Component;
import java.awt.Font;
import java.awt.Polygon;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.DefaultListModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.ButtonGroup;
import javax.swing.JToggleButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.ScrollPaneConstants;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.api.Scene;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.components.colorpicker.ColorPickerManager;
import net.runelite.client.ui.components.colorpicker.RuneliteColorPicker;
import net.runelite.client.util.Filepath;

@Singleton
final class SkyColorEditor extends PluginPanel
{
	// Legacy area classifications support explicit underground detection.
	private static final String GROUP = "graphicsmod-sky-colors";
	private final ClientToolbar toolbar;
	private final ConfigManager configManager;
	private final GraphicsModConfig config;
	private final RegionManager regions;
	private final List<Entry> entries = new ArrayList<>();
	private final Gson gson;
	private final Entry climateCave;
	private volatile List<Entry> climates;
	private List<Entry> bundledClimates;
	private Long loadedProfileId;
	private volatile Object profileVersion = new Object();
	private List<Entry> lastClimates;
	private final DefaultListModel<Entry> listModel = new DefaultListModel<>();
	private final JList<Entry> list = new JList<Entry>(listModel)
	{
		@Override public boolean getScrollableTracksViewportWidth() { return true; }
	};
	private final JTextField search = new JTextField();
	private final JLabel currentLabel = new JLabel("Current area: none");
	private final JLabel currentSwatch = new JLabel("  ");
	private final JButton clearPreview = new JButton("Clear preview");
	private final JButton saveDefaults = new JButton("Save as defaults");
	private final JButton resetRegions = new JButton("Reset regions");
	private final JToggleButton overworldTab = new JToggleButton("Overworld", true);
	private final JToggleButton caveTab = new JToggleButton("Cave");
	private final ColorPickerManager colorPickerManager;
	private final NavigationButton navigation;
	private volatile Entry current;
	private volatile Entry preview;
	private volatile Integer previewColor;
	private volatile boolean cave;
	private volatile boolean installed;
	private Filepath projectRoot;
	private int displayedColor, transitionFrom, transitionTarget;
	private long transitionStart;
	private Entry transitionEntry;
	private WorldPoint lastPosition;
	private Scene lastScene;
	private int lastWorldView;
	private boolean awaitingScene = true;
	private boolean snapOnNextColor;

	@Inject
	SkyColorEditor(ClientToolbar toolbar, ConfigManager configManager, RegionManager regions, Gson gson,
		GraphicsModConfig config,
		ColorPickerManager colorPickerManager)
	{
		super(false);
		this.toolbar = toolbar;
		this.configManager = configManager;
		this.config = config;
		this.gson = gson;
		this.regions = regions;
		this.colorPickerManager = colorPickerManager;
		climateCave = new Entry("Underground", null, null, Color.BLACK, true, null, "climate_cave");
		InputStream stream = SkyColorEditor.class.getResourceAsStream("sky-area-classification.json");
		if (stream == null) throw new IllegalStateException("Sky color defaults are missing");
		try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
		{
			JsonArray data = gson.fromJson(reader, JsonArray.class);
			for (JsonElement item : data)
			{
				String area = item.getAsJsonObject().get("area").getAsString();
				RegionManager.Area bounds = regions.namedArea(area);
				boolean underground = item.getAsJsonObject().get("underground").getAsBoolean();
				boolean black = item.getAsJsonObject().get("black").getAsBoolean();
				if (bounds != null) entries.add(new Entry(area, bounds, null, black ? Color.BLACK : Color.WHITE, underground, null));
			}
		}
		catch (java.io.IOException ex)
		{
			throw new IllegalStateException("Could not load sky color defaults", ex);
		}
		reloadClimateGeometry();
		BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = icon.createGraphics();
		graphics.setColor(new Color(112, 168, 230));
		graphics.fillOval(1, 1, 14, 14);
		graphics.setColor(new Color(240, 245, 255));
		graphics.fillOval(6, 5, 7, 5);
		graphics.dispose();
		navigation = NavigationButton.builder().tooltip("Sky colors").icon(icon).priority(8).panel(this).build();
		setBackground(new Color(30, 31, 34));
		setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
		setLayout(new BorderLayout(0, 8));
		JPanel top = new JPanel(new BorderLayout(0, 6));
		top.setOpaque(false);
		currentLabel.setForeground(new Color(235, 235, 235));
		currentLabel.setFont(currentLabel.getFont().deriveFont(Font.BOLD, 13f));
		top.add(currentLabel, BorderLayout.NORTH);
		JPanel currentRow = new JPanel(new BorderLayout(8, 0));
		currentRow.setOpaque(false);
		currentSwatch.setOpaque(true);
		currentSwatch.setPreferredSize(new Dimension(28, 24));
		currentRow.add(currentSwatch, BorderLayout.WEST);
		top.add(currentRow, BorderLayout.CENTER);
		search.setToolTipText("Search areas");
		search.setBackground(new Color(45, 47, 51));
		search.setForeground(Color.WHITE);
		search.setCaretColor(Color.WHITE);
		search.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(new Color(75, 77, 82)), BorderFactory.createEmptyBorder(7, 8, 7, 8)));
		JPanel filters = new JPanel(new BorderLayout(0, 6));
		filters.setOpaque(false);
		filters.add(search, BorderLayout.NORTH);
		JPanel tabs = new JPanel(new java.awt.GridLayout(1, 2, 4, 0));
		tabs.setOpaque(false);

		ButtonGroup tabGroup = new ButtonGroup();
		tabGroup.add(overworldTab);
		tabGroup.add(caveTab);
		for (JToggleButton tab : new JToggleButton[]{overworldTab, caveTab})
		{
			styleButton(tab);
			tab.setContentAreaFilled(false);
			tab.setOpaque(true);
			Runnable updateTab = () -> {
				tab.setBackground(tab.isSelected() ? new Color(64, 76, 89) : ColorScheme.DARKER_GRAY_COLOR);
				tab.setForeground(tab.isSelected() ? Color.WHITE : new Color(190, 195, 200));
			};
			tab.addItemListener(e -> updateTab.run());
			updateTab.run();
			tab.addActionListener(e -> refreshList());
			tabs.add(tab);
		}
		filters.add(tabs, BorderLayout.SOUTH);
		top.add(filters, BorderLayout.SOUTH);
		add(top, BorderLayout.NORTH);
		list.setBackground(new Color(35, 37, 40));
		list.setForeground(new Color(225, 225, 225));
		list.setSelectionBackground(new Color(62, 74, 88));
		list.setSelectionForeground(Color.WHITE);
		list.setCellRenderer(new AreaRenderer());
		JScrollPane scroll = new JScrollPane(list);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getVerticalScrollBar().setUnitIncrement(28);
		scroll.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));
		scroll.getVerticalScrollBar().setUI(new BasicScrollBarUI()
		{
			@Override protected void configureScrollBarColors()
			{
				trackColor = ColorScheme.DARKER_GRAY_COLOR;
				thumbColor = ColorScheme.LIGHT_GRAY_COLOR;
			}
			@Override protected JButton createDecreaseButton(int orientation) { return emptyScrollButton(); }
			@Override protected JButton createIncreaseButton(int orientation) { return emptyScrollButton(); }
		});
		add(scroll, BorderLayout.CENTER);
		JPanel buttons = new JPanel(new java.awt.GridLayout(1, 3, 4, 0));
		buttons.setOpaque(false);
		JButton edit = new JButton("Edit");
		JButton reset = new JButton("Reset");
		styleButton(edit);
		styleButton(reset);
		styleButton(clearPreview);
		buttons.add(edit);
		buttons.add(reset);
		buttons.add(clearPreview);
		JPanel footer = new JPanel(new BorderLayout());
		footer.setOpaque(false);
		footer.add(buttons, BorderLayout.NORTH);
		if (BuildInfo.DEVELOPER_TOOLS)
		{
			JPanel developerButtons = new JPanel(new java.awt.GridLayout(1, 2, 4, 0));
			developerButtons.setOpaque(false);
			styleButton(saveDefaults);
			styleButton(resetRegions);
			saveDefaults.setToolTipText("Write current polygon boundaries and area sky colors into the bundled defaults.");
			resetRegions.setToolTipText("Discard profile edits to polygon boundaries and area sky colors, restoring bundled defaults.");
			developerButtons.add(saveDefaults);
			developerButtons.add(resetRegions);
			footer.add(developerButtons, BorderLayout.SOUTH);
		}
		footer.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
		add(footer, BorderLayout.SOUTH);
		clearPreview.setEnabled(false);
		edit.addActionListener(e -> edit(list.getSelectedValue() == null ? current : list.getSelectedValue()));
		reset.addActionListener(e -> reset(list.getSelectedValue() == null ? current : list.getSelectedValue()));
		clearPreview.addActionListener(e -> clearPreview());
		if (BuildInfo.DEVELOPER_TOOLS)
		{
			saveDefaults.addActionListener(e -> saveDefaults());
			resetRegions.addActionListener(e -> resetRegionEdits());
		}
		list.addMouseListener(new MouseAdapter()
		{
			@Override public void mouseClicked(MouseEvent event)
			{
				int index = list.locationToIndex(event.getPoint());
				if (index < 0 || !list.getCellBounds(index, index).contains(event.getPoint())) return;
				Entry selected = listModel.get(index);
				preview = selected;
				previewColor = null;
				clearPreview.setEnabled(true);
				if (event.getClickCount() == 2) edit(selected);
			}
		});
		search.getDocument().addDocumentListener(new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e) { refreshList(); }
			public void removeUpdate(DocumentEvent e) { refreshList(); }
			public void changedUpdate(DocumentEvent e) { refreshList(); }
		});
		refreshList();
	}

	void setEnabledInSidebar(boolean enabled)
	{
		if (enabled == installed) return;
		installed = enabled;
		if (enabled) toolbar.addNavigation(navigation);
		else
		{
			toolbar.removeNavigation(navigation);
			preview = null;
			previewColor = null;
			SwingUtilities.invokeLater(() -> clearPreview.setEnabled(false));
		}
	}

	boolean isPreviewing() { return preview != null; }
	boolean isCave() { return cave; }

	List<Entry> climateEntries() { return climates; }

	void schemeChanged()
	{
		SwingUtilities.invokeLater(() -> {
			clearPreview();

			refreshList();
		});
	}

	void climateProfileChanged()
	{
		profileVersion = new Object();
		SwingUtilities.invokeLater(() -> {
			reloadClimateGeometry();
			schemeChanged();
		});
	}

	private void reloadClimateGeometry()
	{
		Long profileId = activeProfileId();
		bundledClimates = List.copyOf(bundledClimateGeometry());
		List<Entry> loaded = bundledClimates;
		String saved = configManager.getConfiguration(GROUP, "climateGeometry");
		try
		{
			if (saved != null)
			{
				List<Entry> overrides = readClimateGeometry(gson.fromJson(saved, JsonArray.class));
				var byKey = new java.util.LinkedHashMap<String, Entry>();
				for (Entry entry : overrides) byKey.put(entry.key, entry);
				loaded = new ArrayList<>();
				List<Entry> bundled = new ArrayList<>();
				for (Entry entry : bundledClimates)
				{
					Entry override = byKey.remove(entry.key);
					bundled.add(override == null ? entry : withShape(entry, override.shape));
				}
				loaded.addAll(byKey.values());
				loaded.addAll(bundled);
			}
		}
		catch (RuntimeException ex)
		{
			loaded = bundledClimates;
		}
		climates = List.copyOf(loaded);
		loadedProfileId = profileId;
	}

	private Long activeProfileId()
	{
		ConfigProfile profile = configManager.getProfile();
		return profile == null ? null : profile.getId();
	}

	private List<Entry> bundledClimateGeometry()
	{
		InputStream input = SkyColorEditor.class.getResourceAsStream("climate-sky-regions.json");
		if (input == null) throw new IllegalStateException("Climate sky regions are missing");
		try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8))
		{
			return readClimateGeometry(gson.fromJson(reader, JsonArray.class));
		}
		catch (java.io.IOException ex)
		{
			throw new IllegalStateException("Could not read climate sky regions", ex);
		}
	}

	private List<Entry> readClimateGeometry(JsonArray data)
	{
		List<Entry> result = new ArrayList<>();
		for (JsonElement element : data)
		{
			var object = element.getAsJsonObject();
			String id = object.get("id").getAsString();
			// Older profiles can still contain overrides for these retired regions.
			if ("mainland".equals(id) || "kourend".equals(id)
				|| "cave-the-stranglewood-quest-underground-areas-1".equals(id)) continue;
			boolean underground = object.has("underground") && object.get("underground").getAsBoolean();
			String group = object.has("group") ? object.get("group").getAsString() : null;
			Entry entry = new Entry(object.get("name").getAsString(), null, null,
				Color.decode("#" + object.get("color").getAsString()), underground, group, "climate_" + id);
			if (object.has("linkedAreas"))
			{
				List<RegionManager.Area> links = new ArrayList<>();
				for (JsonElement link : object.getAsJsonArray("linkedAreas"))
				{
					RegionManager.Area area = regions.namedArea(link.getAsString());
					if (area == null) throw new IllegalArgumentException("Unknown linked sky area: " + link.getAsString());
					links.add(area);
				}
				entry.linkedAreas = List.copyOf(links);
			}
			entry.offMapSurface = object.has("offMapSurface") && object.get("offMapSurface").getAsBoolean();
			if (underground) entry.source = object.get("source").getAsString();
			if (object.has("planes"))
			{
				entry.planes = 0;
				for (JsonElement plane : object.getAsJsonArray("planes")) entry.planes |= 1 << plane.getAsInt();
			}
			List<Point> points = new ArrayList<>();
			for (JsonElement vertex : object.getAsJsonArray("vertices"))
			{
				JsonArray pair = vertex.getAsJsonArray();
				points.add(new Point(pair.get(0).getAsInt(), pair.get(1).getAsInt()));
			}
			entry.shape = polygon(points);
			if (!validShape(entry.shape)) throw new IllegalArgumentException("Invalid climate outline: " + entry.name);
			entry.shape = addBoundaryHandles(points, entry.shape, minimumClimateCorners(id));
			result.add(entry);
		}
		return result;
	}

	private static int minimumClimateCorners(String id)
	{
		switch (id)
		{
			case "tirannwn":
			case "desert": return 28;
			case "eastern": return 24;
			case "poison-waste": return 23;
			case "avium":
			case "varlamore-highlands": return 22;
			case "kebos": return 21;
			case "darkmeyer": return 20;
			case "custodia":
			case "auburn":
			case "wilderness":
			case "rainforest": return 18;
			case "lovakengj":
			case "aldarin": return 16;
			case "fremennik": return 14;
			case "white-wolf":
			case "ape-atoll": return 12;
			default: return 0;
		}
	}

	private static Polygon addBoundaryHandles(List<Point> points, Polygon shape, int minimumCorners)
	{
		while (points.size() < minimumCorners)
		{
			int longestEdge = -1;
			double longestLength = 0;
			for (int i = 0; i < points.size(); i++)
			{
				double length = points.get(i).distanceSq(points.get((i + 1) % points.size()));
				if (length > longestLength)
				{
					longestEdge = i;
					longestLength = length;
				}
			}
			if (longestLength < 16) break;
			Point a = points.get(longestEdge);
			Point b = points.get((longestEdge + 1) % points.size());
			Point midpoint = new Point((int) Math.round((a.x + b.x) / 2.0),
				(int) Math.round((a.y + b.y) / 2.0));
			points.add(longestEdge + 1, midpoint);
			Polygon expanded = polygon(points);
			if (!validShape(expanded)) break;
			shape = expanded;
		}
		return shape;
	}

	void replaceShape(Entry entry, Polygon shape)
	{
		if (!climates.contains(entry)) return;
		List<Entry> updated = new ArrayList<>(climates);
		updated.set(updated.indexOf(entry), withShape(entry, shape));
		climates = List.copyOf(updated);
		SwingUtilities.invokeLater(this::refreshList);
		saveClimateGeometry();
	}

	private Entry withShape(Entry entry, Polygon shape)
	{
		Entry replacement = new Entry(entry.name, entry.area, null, new Color(entry.defaultColor), entry.underground,
			entry.group, entry.key);
		replacement.source = entry.source;
		replacement.linkedAreas = entry.linkedAreas;
		replacement.offMapSurface = entry.offMapSurface;
		replacement.planes = entry.planes;
		replacement.color = entry.color;
		replacement.shape = shape;
		return replacement;
	}

	private void saveClimateGeometry()
	{
		JsonArray data = new JsonArray();
		for (Entry entry : climates)
		{
			boolean changed = true;
			for (Entry bundled : bundledClimates)
			{
				if (entry.key.equals(bundled.key))
				{
					changed = !sameShape(entry.shape, bundled.shape);
					break;
				}
			}
			if (!changed) continue;
			var object = new com.google.gson.JsonObject();
			object.addProperty("name", entry.name);
			object.addProperty("id", entry.key.substring("climate_".length()));
			object.addProperty("color", String.format("%06X", entry.defaultColor));
			if (!entry.linkedAreas.isEmpty())
			{
				JsonArray links = new JsonArray();
				for (RegionManager.Area area : entry.linkedAreas) links.add(area.name);
				object.add("linkedAreas", links);
			}
			if (entry.group != null) object.addProperty("group", entry.group);
			if (entry.underground)
			{
				object.addProperty("underground", true);
				object.addProperty("source", entry.source);
			}
			if (entry.offMapSurface) object.addProperty("offMapSurface", true);
			if (entry.underground || entry.offMapSurface)
			{
				JsonArray planes = new JsonArray();
				for (int plane = 0; plane < 4; plane++)
				{
					if ((entry.planes & 1 << plane) != 0) planes.add(plane);
				}
				object.add("planes", planes);
			}
			Polygon shape = entry.shape;
			JsonArray vertices = new JsonArray();
			for (int i = 0; i < shape.npoints; i++)
			{
				JsonArray pair = new JsonArray();
				pair.add(shape.xpoints[i]);
				pair.add(shape.ypoints[i]);
				vertices.add(pair);
			}
			object.add("vertices", vertices);
			data.add(object);
		}
		if (data.size() == 0)
		{
			configManager.unsetConfiguration(GROUP, "climateGeometry");
		}
		else
		{
			configManager.setConfiguration(GROUP, "climateGeometry", gson.toJson(data));
		}
	}

	private JsonArray serializeClimateDefaults(List<Entry> entries)
	{
		JsonArray data = new JsonArray();
		for (Entry entry : entries)
		{
			var object = new com.google.gson.JsonObject();
			object.addProperty("name", entry.name);
			object.addProperty("id", entry.key.substring("climate_".length()));
			int color = entry.color == null ? entry.defaultColor : entry.color;
			object.addProperty("color", String.format("%06X", color));
			if (!entry.linkedAreas.isEmpty())
			{
				JsonArray links = new JsonArray();
				for (RegionManager.Area area : entry.linkedAreas) links.add(area.name);
				object.add("linkedAreas", links);
			}
			if (entry.group != null) object.addProperty("group", entry.group);
			if (entry.underground)
			{
				object.addProperty("underground", true);
				object.addProperty("source", entry.source);
			}
			if (entry.offMapSurface) object.addProperty("offMapSurface", true);
			if (entry.underground || entry.offMapSurface)
			{
				JsonArray planes = new JsonArray();
				for (int plane = 0; plane < 4; plane++)
				{
					if ((entry.planes & 1 << plane) != 0) planes.add(plane);
				}
				object.add("planes", planes);
			}
			JsonArray vertices = new JsonArray();
			for (int i = 0; i < entry.shape.npoints; i++)
			{
				JsonArray pair = new JsonArray();
				pair.add(entry.shape.xpoints[i]);
				pair.add(entry.shape.ypoints[i]);
				vertices.add(pair);
			}
			object.add("vertices", vertices);
			data.add(object);
		}
		return data;
	}

	private void saveDefaults()
	{
		if (!BuildInfo.DEVELOPER_TOOLS) return;
		String projectDirectory = System.getProperty("enhancedOldSchool.projectDir");
		if (projectDirectory == null || projectDirectory.isEmpty())
		{
			JOptionPane.showMessageDialog(this, "Run the development client from the project to save bundled defaults.",
				"Cannot save defaults", JOptionPane.ERROR_MESSAGE);
			return;
		}
		int confirmation = JOptionPane.showConfirmDialog(this,
			"Save all current sky-region polygons and area colors as the plugin defaults?\n\nThis updates the bundled climate region file. Other settings are unchanged.",
			"Save sky-region defaults", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
		if (confirmation != JOptionPane.YES_OPTION) return;

		if (projectRoot == null)
		{
			List<Filepath> selected = new Filepath.Chooser()
				.setIsOpen()
				.setAcceptsDirectories()
				.setDialogTitle("Select the Enhanced Old School project folder")
				.showDialog(this);
			if (selected.isEmpty()) return;

			Filepath chosenRoot = selected.get(0);
			java.nio.file.Path expectedRoot = Paths.get(projectDirectory).toAbsolutePath().normalize();
			java.nio.file.Path selectedRoot = Paths.get(chosenRoot.toString()).toAbsolutePath().normalize();
			if (!expectedRoot.equals(selectedRoot))
			{
				JOptionPane.showMessageDialog(this,
					"Select the project folder used to launch this development client.",
					"Wrong project folder", JOptionPane.ERROR_MESSAGE);
				return;
			}
			projectRoot = chosenRoot;
		}
		Filepath target = projectRoot.join("src", "main", "resources", "com", "runelitegraphicsmod",
			"climate-sky-regions.json");
		if (!target.isFile())
		{
			JOptionPane.showMessageDialog(this, "The bundled climate sky region file is missing from the project folder.",
				"Cannot save defaults", JOptionPane.ERROR_MESSAGE);
			return;
		}

		List<Entry> defaults = makeDefaultsSnapshot(climates);
		String json = gson.newBuilder().setPrettyPrinting().create().toJson(serializeClimateDefaults(defaults));
		Long profileId = loadedProfileId;
		Object version = profileVersion;
		String originalGeometry = configManager.getConfiguration(GROUP, "climateGeometry");
		saveDefaults.setEnabled(false);
		CompletableFuture.runAsync(() -> writeDefaultsFile(target, json))
			.whenComplete((ignored, failure) -> SwingUtilities.invokeLater(() -> {
				saveDefaults.setEnabled(true);
				if (failure != null)
				{
					Throwable cause = failure instanceof CompletionException && failure.getCause() != null
						? failure.getCause() : failure;
					JOptionPane.showMessageDialog(this, "Could not save sky-region defaults: " + cause.getMessage(),
						"Save failed", JOptionPane.ERROR_MESSAGE);
					return;
				}
				String currentJson = gson.newBuilder().setPrettyPrinting().create()
					.toJson(serializeClimateDefaults(makeDefaultsSnapshot(climates)));
				boolean installedDefaults = false;
				synchronized (configManager)
				{
					if (profileId != null && profileId.equals(activeProfileId()) && version == profileVersion
						&& json.equals(currentJson)
						&& Objects.equals(originalGeometry, configManager.getConfiguration(GROUP, "climateGeometry")))
					{
						installDefaults(defaults);
						installedDefaults = true;
					}
				}
				if (!installedDefaults)
				{
					JOptionPane.showMessageDialog(this,
						"Defaults were saved, but the editor changed while saving. Your newer edits were kept. Restart the client before resetting to defaults.",
						"Defaults saved", JOptionPane.INFORMATION_MESSAGE);
					return;
				}
				JOptionPane.showMessageDialog(this, "Sky-region polygons and colors are now the bundled defaults.",
					"Defaults saved", JOptionPane.INFORMATION_MESSAGE);
			}));
	}

	private void writeDefaultsFile(Filepath target, String json)
	{
		Filepath temp = null;
		try
		{
			Filepath parent = target.getParent();
			temp = parent.createTempFile("climate-sky-regions-", ".json.tmp");
			temp.write(json, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
			try
			{
				temp.moveTo(target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			}
			catch (AtomicMoveNotSupportedException ex)
			{
				temp.moveTo(target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException ex)
		{
			throw new CompletionException(ex);
		}
		finally
		{
			if (temp != null)
			{
				try { temp.deleteIfExists(); }
				catch (IOException ignored) { }
			}
		}
	}

	private List<Entry> makeDefaultsSnapshot(List<Entry> entries)
	{
		List<Entry> defaults = new ArrayList<>(entries.size());
		for (Entry entry : entries)
		{
			int color = entry.color == null ? entry.defaultColor : entry.color;
			Entry copy = new Entry(entry.name, entry.area, new Color(color), new Color(color), entry.underground,
				entry.group, entry.key);
			copy.source = entry.source;
			copy.linkedAreas = entry.linkedAreas;
			copy.offMapSurface = entry.offMapSurface;
			copy.planes = entry.planes;
			copy.color = color;
			copy.shape = new Polygon(entry.shape.xpoints, entry.shape.ypoints, entry.shape.npoints);
			defaults.add(copy);
		}
		return List.copyOf(defaults);
	}

	private void installDefaults(List<Entry> defaults)
	{
		for (Entry entry : climates) configManager.unsetConfiguration(GROUP, entry.key);
		configManager.unsetConfiguration(GROUP, "climateGeometry");
		bundledClimates = defaults;
		climates = defaults;
		if (current != null)
		{
			Entry replacement = findClimate(defaults, current.key);
			if (replacement != null) current = replacement;
		}
		preview = null;
		previewColor = null;
		refreshList();
		list.clearSelection();
		clearPreview.setEnabled(false);
		updateCurrentDisplay(current);
	}

	private void resetRegionEdits()
	{
		if (!BuildInfo.DEVELOPER_TOOLS) return;
		int confirmation = JOptionPane.showConfirmDialog(this,
			"Discard all profile edits to sky-region polygons and area colors, restoring the bundled defaults?\n\nOther settings are unchanged.",
			"Reset sky-region edits", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
		if (confirmation != JOptionPane.YES_OPTION) return;

		for (Entry entry : climates) configManager.unsetConfiguration(GROUP, entry.key);
		configManager.unsetConfiguration(GROUP, "climateGeometry");
		for (Entry entry : bundledClimates) entry.color = entry.defaultColor;
		climates = List.copyOf(bundledClimates);
		if (current != null)
		{
			Entry replacement = findClimate(climates, current.key);
			if (replacement != null) current = replacement;
		}
		preview = null;
		previewColor = null;
		refreshList();
		list.clearSelection();
		clearPreview.setEnabled(false);
		updateCurrentDisplay(current);
	}

	private static boolean sameShape(Polygon a, Polygon b)
	{
		if (a.npoints != b.npoints) return false;
		for (int i = 0; i < a.npoints; i++)
		{
			if (a.xpoints[i] != b.xpoints[i] || a.ypoints[i] != b.ypoints[i]) return false;
		}
		return true;
	}

	private static Polygon polygon(List<Point> points)
	{
		Polygon polygon = new Polygon();
		for (Point point : points) polygon.addPoint(point.x, point.y);
		return polygon;
	}

	static boolean validShape(Polygon polygon)
	{
		if (polygon.npoints < 3) return false;
		int[] x = polygon.xpoints, y = polygon.ypoints;
		long area = 0;
		for (int i = 0; i < polygon.npoints; i++)
		{
			int next = (i + 1) % polygon.npoints;
			if (x[i] == x[next] && y[i] == y[next]) return false;
			area += (long) x[i] * y[next] - (long) x[next] * y[i];
			for (int j = i + 2; j < polygon.npoints; j++)
			{
				int end = (j + 1) % polygon.npoints;
				if (end == i) continue;
				if (java.awt.geom.Line2D.linesIntersect(x[i], y[i], x[next], y[next], x[j], y[j], x[end], y[end])) return false;
			}
		}
		return area != 0;
	}

	boolean isCurrent(Entry entry) { return entry == current; }

	private void clearPreview()
	{
		preview = null;
		previewColor = null;
		list.clearSelection();
		clearPreview.setEnabled(false);
	}

	private static JButton emptyScrollButton()
	{
		JButton button = new JButton();
		button.setPreferredSize(new Dimension(0, 0));
		return button;
	}

	private static void styleButton(javax.swing.AbstractButton button)
	{
		button.setContentAreaFilled(false);
		button.setOpaque(true);
		button.setBackground(ColorScheme.DARK_GRAY_COLOR);
		button.setForeground(Color.WHITE);
		button.setFocusPainted(false);
		button.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(new Color(75, 77, 82)), BorderFactory.createEmptyBorder(6, 4, 6, 4)));
	}

	void updateCurrent(Scene scene, LocalPoint local, int plane, int worldView)
	{
		boolean inMainView = worldView == scene.getWorldViewId();
		int x = scene.getBaseX() + local.getSceneX();
		int y = scene.getBaseY() + local.getSceneY();
		List<Entry> climateRegions = climates;
		if (!awaitingScene && scene == lastScene && worldView == lastWorldView && climateRegions == lastClimates
			&& lastPosition != null && x == lastPosition.getX() && y == lastPosition.getY() && plane == lastPosition.getPlane())
		{
			return;
		}
		int movementLimit = inMainView ? 2 : 16;
		boolean jumped = lastPosition != null && (plane != lastPosition.getPlane()
			|| Math.abs(x - lastPosition.getX()) > movementLimit
			|| Math.abs(y - lastPosition.getY()) > movementLimit);
		if (awaitingScene || jumped || scene != lastScene) snapOnNextColor = true;
		awaitingScene = false;
		lastClimates = climateRegions;
		lastPosition = new WorldPoint(x, y, plane);
		lastScene = scene;
		lastWorldView = worldView;
		WorldPoint point = inMainView ? WorldPoint.fromLocalInstance(scene, local, plane) : lastPosition;
		Entry legacyMatch = legacyAt(point);
		Entry match = climateAt(climateRegions, point, legacyMatch, inMainView);
		Entry classifiedArea = match != null ? match : legacyMatch;
		cave = usesCaveSky(point, classifiedArea == null ? null : classifiedArea.underground);
		setCurrent(match);
	}

	static boolean usesCaveSky(WorldPoint point, Boolean classifiedUnderground)
	{
		return classifiedUnderground != null ? classifiedUnderground : WorldPoint.getMirrorPoint(point, true).getY() >= 4160;
	}

	private Entry legacyAt(WorldPoint point)
	{
		for (Entry entry : entries)
		{
			if (regions.contains(entry.area, point)) return entry;
		}
		return null;
	}

	Entry mapClimateAt(List<Entry> climateRegions, WorldPoint point, boolean surfaceAtlas)
	{
		return climateAt(climateRegions, point, surfaceAtlas ? null : legacyAt(point), !surfaceAtlas);
	}

	private Entry climateAt(List<Entry> climateRegions, WorldPoint point, Entry legacyMatch, boolean onFoot)
	{
		boolean underground = onFoot && (legacyMatch != null ? legacyMatch.underground
			: WorldPoint.getMirrorPoint(point, true).getY() >= 4224);
		for (Entry entry : climateRegions)
		{
			if (entry.underground) continue;
			// A city can use the same climate entry as its surface region even
			// when the game places its real tiles elsewhere on the atlas.
			if (onFoot && (!underground || legacyMatch == null))
			{
				for (RegionManager.Area link : entry.linkedAreas)
				{
					if (regions.contains(link, point)) return entry;
				}
			}
			if (!entry.contains(point)) continue;
			if (!underground || entry.offMapSurface && legacyMatch == null) return entry;
		}
		return underground ? caveAt(climateRegions, point, legacyMatch) : null;
	}

	private Entry caveAt(List<Entry> climateRegions, WorldPoint point, Entry legacyMatch)
	{
		// Keep specific black cave entries ahead of broader imported colored areas.
		int lastPriority = legacyMatch != null && legacyMatch.underground
			&& (legacyMatch.defaultColor == null || legacyMatch.defaultColor == 0)
			? entries.indexOf(legacyMatch) : entries.size() - 1;
		for (Entry entry : climateRegions)
		{
			if (!entry.underground || !entry.contains(point)) continue;
			for (int i = 0; i <= lastPriority; i++)
			{
				if (entries.get(i).name.equals(entry.source)) return entry;
			}
		}
		return climateCave;
	}

	void sceneLoading()
	{
		awaitingScene = true;
	}

	int defaultSky(int runeliteSky, GraphicsModConfig config)
	{
		Color override = cave ? config.skyCaveOverride() : config.skyOverworldOverride();
		return override == null ? runeliteSky : override.getRGB() & 0xffffff;
	}

	void resetTransition()
	{
		transitionStart = 0;
	}

	void refreshDefaults()
	{
		SwingUtilities.invokeLater(() -> {
			list.repaint();
			updateCurrentDisplay(current);
		});
	}

	private void setCurrent(Entry entry)
	{
		if (current == entry) return;
		current = entry;
		preview = null;
		previewColor = null;
		SwingUtilities.invokeLater(() -> {
			updateCurrentDisplay(entry);
			list.clearSelection();
			clearPreview.setEnabled(false);
		});
	}

	private void updateCurrentDisplay(Entry entry)
	{
		currentLabel.setText(entry == null ? "Default sky"
			: "<html>" + entry.name.replace('_', ' ').replace("&", "&amp;").replace("<", "&lt;") + "<br><font color='#aeb4bd'>"
				+ String.format("#%06X", entry.effectiveColor()) + "</font></html>");
		currentSwatch.setBackground(entry == null ? new Color(50, 52, 55) : new Color(entry.effectiveColor()));
	}

	int color(int fallback)
	{
		Entry previewEntry = preview;
		Entry entry = previewEntry != null ? previewEntry : current;
		Integer chosenPreview = previewColor;
		int target = entry == null ? fallback & 0xffffff
			: previewEntry != null && chosenPreview != null ? chosenPreview : entry.effectiveColor();
		long now = System.nanoTime();
		if (snapOnNextColor)
		{
			snapOnNextColor = false;
			transitionFrom = transitionTarget = displayedColor = target;
			transitionEntry = entry;
			transitionStart = now;
			return target;
		}
		if (transitionStart == 0)
		{
			displayedColor = fallback & 0xffffff;
			transitionFrom = displayedColor;
			transitionTarget = target;
			transitionEntry = entry;
			transitionStart = now;
		}
		else if (entry != transitionEntry || (entry != null && target != transitionTarget))
		{
			displayedColor = SkyColorMath.blend(transitionFrom, transitionTarget, now - transitionStart);
			transitionFrom = displayedColor;
			transitionTarget = target;
			transitionEntry = entry;
			transitionStart = now;
		}
		else if (entry == null)
		{
			// RuneLite can continuously blend its own fallback sky.
			transitionTarget = target;
		}
		return displayedColor = SkyColorMath.blend(transitionFrom, transitionTarget, now - transitionStart);
	}

	private void refreshList()
	{
		String query = search.getText().trim().toLowerCase(java.util.Locale.ROOT);
		listModel.clear();
		java.util.Set<String> shown = new java.util.HashSet<>();
		List<Entry> active = climates;
		for (Entry entry : active)
		{
			if (entry.underground != caveTab.isSelected()) continue;
			if (entry.group == null)
			{
				if (entry.name.toLowerCase(java.util.Locale.ROOT).contains(query)) listModel.addElement(entry);
			}
			else if (shown.add(entry.group))
			{
				boolean matches = entry.group.toLowerCase(java.util.Locale.ROOT).contains(query);
				for (Entry member : active)
				{
					if (entry.group.equals(member.group) && member.name.toLowerCase(java.util.Locale.ROOT).contains(query)) matches = true;
				}
				if (matches) listModel.addElement(entry);
			}
		}
	}

	private boolean sameGroup(Entry a, Entry b)
	{
		return a == b || a != null && b != null && a.group != null && a.group.equals(b.group);
	}

	private void edit(Entry entry)
	{
		Long profileId = loadedProfileId;
		Object version = profileVersion;
		if (entry == null || !climates.contains(entry) || profileId == null || !profileId.equals(activeProfileId())) return;
		RuneliteColorPicker picker = colorPickerManager.create(this, new Color(entry.effectiveColor()),
			"Sky color: " + (entry.group == null ? entry.name.replace('_', ' ') : entry.group), false);
		picker.setOnColorChange(color -> {
			if (version == profileVersion && preview == entry) previewColor = color.getRGB() & 0xffffff;
		});
		picker.setOnClose(color -> {
			int selectedColor = color.getRGB() & 0xffffff;
			if (preview == entry) previewColor = null;
			Entry edited;
			// RuneLite uses this monitor when it replaces the active configuration.
			synchronized (configManager)
			{
				if (!profileId.equals(activeProfileId()) || version != profileVersion) return;
				edited = findClimate(climates, entry.key);
				if (edited == null) return;
				for (Entry member : colorMembers(edited))
				{
					if (!sameGroup(edited, member)) continue;
					member.color = selectedColor;
					configManager.setConfiguration(GROUP, member.key, String.format("%06X", selectedColor));
				}
			}
			list.repaint();
			if (sameGroup(edited, current)) updateCurrentDisplay(current);
		});
		picker.setLocationRelativeTo(this);
		picker.setVisible(true);
	}

	private List<Entry> colorMembers(Entry entry)
	{
		return entry.group == null ? List.of(entry) : climates;
	}

	private void reset(Entry entry)
	{
		if (entry == null) return;
		List<Entry> updated = new ArrayList<>(climates);
		java.util.Map<String, Entry> bundledByKey = new java.util.HashMap<>();
		for (Entry bundled : bundledClimates) bundledByKey.put(bundled.key, bundled);
		for (Entry member : colorMembers(entry))
		{
			if (!sameGroup(entry, member)) continue;
			configManager.unsetConfiguration(GROUP, member.key);
			member.color = member.defaultColor;
			for (int i = 0; i < updated.size(); i++)
			{
				Entry climate = updated.get(i);
				if (!climate.key.equals(member.key)) continue;
				Entry bundled = bundledByKey.get(member.key);
				Entry reset = bundled == null ? climate : withShape(climate, bundled.shape);
				reset.color = reset.defaultColor;
				updated.set(i, reset);
				break;
			}
		}
		climates = List.copyOf(updated);
		saveClimateGeometry();
		if (sameGroup(entry, current))
		{
			Entry replacement = findClimate(updated, current.key);
			if (replacement != null) current = replacement;
		}
		preview = null;
		previewColor = null;
		SwingUtilities.invokeLater(() -> {
			refreshList();
			list.clearSelection();
			clearPreview.setEnabled(false);
			updateCurrentDisplay(current);
		});
	}

	private Entry findClimate(List<Entry> entries, String key)
	{
		if (key == null) return current;
		for (Entry candidate : entries)
		{
			if (key.equals(candidate.key)) return candidate;
		}
		return null;
	}

	final class Entry
	{
		final String name, key, group;
		final RegionManager.Area area;
		final boolean underground;
		final Integer defaultColor;
		volatile Integer color;
		volatile Polygon shape;
		String source;
		List<RegionManager.Area> linkedAreas = List.of();
		boolean offMapSurface;
		int planes = 0b1111;

		boolean contains(WorldPoint point)
		{
			return (planes & 1 << point.getPlane()) != 0 && shape.contains(point.getX(), point.getY());
		}

		Entry(String name, RegionManager.Area area, Color color, Color explicitDefault, boolean underground, String group)
		{
			this(name, area, color, explicitDefault, underground, group,
				"area_" + Base64.getUrlEncoder().withoutPadding().encodeToString(name.getBytes(StandardCharsets.UTF_8)));
		}

		Entry(String name, RegionManager.Area area, Color color, Color explicitDefault, boolean underground, String group, String key)
		{
			this.name = name;
			this.area = area;
			this.underground = underground;
			this.group = group;
			defaultColor = SkyColorMath.defaultColor(color == null ? null : color.getRGB() & 0xffffff,
				explicitDefault == null ? null : explicitDefault.getRGB() & 0xffffff);
			this.key = key;
			reloadColor();
		}

		private void reloadColor()
		{
			String saved = configManager.getConfiguration(GROUP, key);
			Integer value = defaultColor;
			try { if (saved != null) value = Integer.parseInt(saved, 16) & 0xffffff; }
			catch (NumberFormatException ignored) { }
			this.color = value;
		}

		int effectiveColor()
		{
			if (this == climateCave)
			{
				Color fallback = config.skyCaveOverride();
				return fallback == null ? 0 : fallback.getRGB() & 0xffffff;
			}
			Integer value = color;
			if (value != null) return value;
			Color fallback = config.skyCaveOverride();
			return fallback == null ? 0 : fallback.getRGB() & 0xffffff;
		}

		@Override public String toString()
		{
			String label = group == null ? name.replace('_', ' ') : group;
			boolean changed = false, mixed = false;
			for (Entry member : colorMembers(this))
			{
				if (!sameGroup(this, member)) continue;
				changed |= !java.util.Objects.equals(member.color, member.defaultColor);
				mixed |= member.effectiveColor() != effectiveColor();
			}
			return label + (mixed ? " (mixed)" : "") + (changed ? " *" : "");
		}
	}

	private static final class AreaRenderer extends DefaultListCellRenderer
	{
		private final JPanel panel = new JPanel(new BorderLayout(8, 0));
		private final JLabel swatch = new JLabel();
		private final JLabel title = new JLabel();
		private final JLabel hex = new JLabel();
		private final JPanel details = new JPanel();

		AreaRenderer()
		{
			panel.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
			swatch.setOpaque(true);
			swatch.setPreferredSize(new Dimension(22, 22));
			swatch.setBorder(BorderFactory.createLineBorder(new Color(105, 108, 112)));
			title.setFont(title.getFont().deriveFont(12f));
			hex.setFont(hex.getFont().deriveFont(Font.PLAIN, 10f));
			hex.setForeground(new Color(175, 180, 185));
			panel.add(swatch, BorderLayout.WEST);
			details.setOpaque(false);
			details.setLayout(new javax.swing.BoxLayout(details, javax.swing.BoxLayout.Y_AXIS));
			details.add(title);
			details.add(hex);
			panel.add(details, BorderLayout.CENTER);
		}

		@Override
		public Component getListCellRendererComponent(JList<?> owner, Object value, int index, boolean selected, boolean focus)
		{
			Entry entry = (Entry) value;
			panel.setBackground(selected ? owner.getSelectionBackground() : owner.getBackground());
			title.setForeground(selected ? owner.getSelectionForeground() : owner.getForeground());
			String name = entry.toString();
			title.setText("<html><div style='width: 135px'>" + name.replace("&", "&amp;").replace("<", "&lt;") + "</div></html>");
			hex.setText(String.format("#%06X", entry.effectiveColor()));
			swatch.setBackground(new Color(entry.effectiveColor()));
			return panel;
		}
	}
}
