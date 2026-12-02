package com.runelitegraphicsmod;

import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.gpu.GpuPluginConfig;

@Slf4j
final class ConfigMigrations
{
	private static final String GPU_SETTINGS_IMPORTED = "gpuSettingsImported";

	private ConfigMigrations()
	{
	}

	static void importGpuSettings(ConfigManager manager, GraphicsModConfig config)
	{
		String group = GraphicsModConfig.GROUP;
		if (manager.getProfile() == null)
		{
			return;
		}
		if (manager.getConfiguration(group, GPU_SETTINGS_IMPORTED) != null)
		{
			migrateLavaSettings(manager);
			migrateWaterBrightness(manager);
			return;
		}

		// Copy saved values once per profile. Leave RuneLite's GPU settings in place.
		for (var item : manager.getConfigDescriptor(config).getItems())
		{
			copyGpuSetting(manager, item.key());
		}
		// The legacy custom keys are also needed by the migrations below.
		String prefix = GpuPluginConfig.GROUP + ".";
		for (String key : manager.getConfigurationKeys(prefix + "graphicsMod"))
		{
			copyGpuSetting(manager, key.substring(prefix.length()));
		}
		copyGpuSetting(manager, "brightTextures");

		migrateBrightTextures(manager);
		migrateSkyGradient(manager);
		migrateRoofMode(manager);
		migrateRimWidth(manager);
		migrateWaterSettings(manager, config);
		migrateLavaSettings(manager);
		manager.setConfiguration(group, GPU_SETTINGS_IMPORTED, true);
	}

	private static void copyGpuSetting(ConfigManager manager, String key)
	{
		if (manager.getConfiguration(GraphicsModConfig.GROUP, key) == null)
		{
			String value = manager.getConfiguration(GpuPluginConfig.GROUP, key);
			if (value != null)
			{
				manager.setConfiguration(GraphicsModConfig.GROUP, key, value);
			}
		}
	}

	static void migrateSkyGradient(ConfigManager configManager)
	{
		String group = GraphicsModConfig.GROUP;
		if (configManager.getConfiguration(group, GraphicsModConfig.SKY_GRADIENT_STRENGTH) == null)
		{
			Integer legacy = configManager.getConfiguration(group, "graphicsModSkyGradient", Integer.class);
			if (legacy != null)
			{
				configManager.setConfiguration(group, GraphicsModConfig.SKY_GRADIENT_STRENGTH,
					-Math.max(0, Math.min(100, legacy)));
			}
		}
	}

	static void migrateBrightTextures(ConfigManager configManager)
	{
		String group = GraphicsModConfig.GROUP;
		if (configManager.getConfiguration(group, GraphicsModConfig.BRIGHT_TEXTURES_STRENGTH) == null)
		{
			String legacy = configManager.getConfiguration(group, "brightTextures");
			if (legacy != null)
			{
				configManager.setConfiguration(group, GraphicsModConfig.BRIGHT_TEXTURES_STRENGTH,
					Boolean.parseBoolean(legacy) ? 100 : 0);
			}
		}
	}

	static void migrateRimWidth(ConfigManager configManager)
	{
		String group = GraphicsModConfig.GROUP;
		if (configManager.getConfiguration(group, "graphicsModRimWidth") == null)
		{
			String width = configManager.getConfiguration(group, "graphicsModRimActorWidth");
			if (width != null) configManager.setConfiguration(group, "graphicsModRimWidth", width);
		}
	}

	static void migrateRoofMode(ConfigManager configManager)
	{
		String group = GraphicsModConfig.GROUP;
		if (configManager.getConfiguration(group, "graphicsModRoofReturnDelay") == null)
		{
			String delay = configManager.getConfiguration(group, "graphicsModRoofGracePeriod");
			if (delay == null) delay = configManager.getConfiguration(group, "graphicsModRoofEntryReturnDelay");
			if (delay != null) configManager.setConfiguration(group, "graphicsModRoofReturnDelay", delay);
		}
		String savedMode = configManager.getConfiguration(group, GraphicsModConfig.ROOF_MODE);
		boolean legacyEnabled = savedMode == null
			&& Boolean.parseBoolean(configManager.getConfiguration(group, "graphicsModProximityRoofs"));
		if ("PLAYER_RADIUS".equals(savedMode) || legacyEnabled)
		{
			boolean hover = legacyEnabled && Boolean.parseBoolean(configManager.getConfiguration(group, "graphicsModRoofRevealOnHover"));
			if (!hover && configManager.getConfiguration(group, GraphicsModConfig.ROOF_PROXIMITY_DISTANCE) == null)
			{
				Integer distance = configManager.getConfiguration(group, "graphicsModRoofTriggerDistanceWholeTiles", Integer.class);
				if (distance != null && distance > 0)
				{
					configManager.setConfiguration(group, GraphicsModConfig.ROOF_PROXIMITY_DISTANCE,
						Math.min(distance, GraphicsModConfig.MAX_ROOF_PROXIMITY_DISTANCE));
				}
			}
			configManager.setConfiguration(group, GraphicsModConfig.ROOF_MODE,
				hover ? GraphicsModConfig.RoofMode.HOVER : GraphicsModConfig.RoofMode.PROXIMITY);
		}
	}

	static void migrateWaterSettings(ConfigManager configManager, GraphicsModConfig config)
	{
		migrateWaterScale(configManager, "graphicsModWaterOpaqueDepth", 62.5f, 125, 187.5f);
		String legacyHighlights = configManager.getConfiguration(GraphicsModConfig.GROUP, "graphicsModWaterHighlights");
		String highlightIntensity = "graphicsModWaterHighlightIntensityNormalized";
		if (legacyHighlights != null && !Boolean.parseBoolean(legacyHighlights)
			&& configManager.getConfiguration(GraphicsModConfig.GROUP, highlightIntensity) == null)
		{
			configManager.setConfiguration(GraphicsModConfig.GROUP, highlightIntensity, 0);
		}
		migrateWaterScale(configManager, "graphicsModWaterHighlightIntensity", 0, 20, 40);
		migrateWaterScale(configManager, "graphicsModShallowsDepth", 125, 250, 375);
		migrateWaterScale(configManager, "graphicsModShallowsReach", 62.5f, 125, 187.5f);
		migrateWaterBrightness(configManager);
		migrateWaterGroup(configManager, config, "graphicsModWaterObjectWaterlines", "graphicsModWaterWorldObjects", "graphicsModWaterWalls", "graphicsModWaterWallDecorations");
		migrateWaterGroup(configManager, config, "graphicsModWaterActorWaterlines", "graphicsModWaterPlayers", "graphicsModWaterNpcs");
	}

	private static void migrateWaterBrightness(ConfigManager manager)
	{
		String group = GraphicsModConfig.GROUP;
		if (manager.getConfiguration(group, GraphicsModConfig.WATER_BRIGHTNESS) != null) return;
		String normalized = manager.getConfiguration(group, "graphicsModWaterBrightnessNormalized");
		String legacy = manager.getConfiguration(group, "graphicsModWaterBrightness");
		if (normalized == null && legacy == null) return;
		try
		{
			float percent = normalized != null ? Integer.parseInt(normalized) * 2f : Float.parseFloat(legacy);
			manager.setConfiguration(group, GraphicsModConfig.WATER_BRIGHTNESS, WaterSettings.migrateBrightness(percent));
		}
		catch (NumberFormatException ex)
		{
			log.debug("Invalid saved water brightness", ex);
		}
	}

	static void migrateLavaSettings(ConfigManager manager)
	{
		String group = GraphicsModConfig.GROUP;
		String minimum = manager.getConfiguration(group, "graphicsModLavaMinBubbleSize");
		String maximum = manager.getConfiguration(group, "graphicsModLavaBubbleSize");
		String sizeKey = "graphicsModLavaBubbleSizeUnified";
		if (manager.getConfiguration(group, sizeKey) == null && (minimum != null || maximum != null))
		{
			try
			{
				manager.setConfiguration(group, sizeKey, LavaSettings.migrateSize(
					minimum == null ? 0 : Integer.parseInt(minimum), maximum == null ? 50 : Integer.parseInt(maximum)));
			}
			catch (NumberFormatException ex)
			{
				log.debug("Invalid saved lava bubble size", ex);
			}
		}
		migrateLavaScale(manager, "graphicsModLavaBubbleSpeed", LavaSettings::migrateSpeed);
		migrateLavaScale(manager, "graphicsModLavaBrightness", LavaSettings::migrateBrightness);
		migrateLavaEdgeWidths(manager);
		migrateLavaEdgeWorldWidth(manager, "graphicsModLavaCrustWidthPixels", "graphicsModLavaCrustWidthWorld");
		migrateLavaEdgeWorldWidth(manager, "graphicsModLavaInnerWidthPixels", "graphicsModLavaInnerWidthWorld");
		migrateLavaEdgeWorldWidth(manager, "graphicsModLavaEdgeSolidPixels", "graphicsModLavaEdgeSolidWorld");
		migrateLavaPercent(manager, "graphicsModLavaDarkSpotFrequency", LavaSettings::darkSpotPercentFromNormalized);
		migrateLavaPercent(manager, "graphicsModLavaBubbleCoverage", LavaSettings::bubbleCoveragePercentFromNormalized);
	}

	private static void migrateLavaEdgeWorldWidth(ConfigManager manager, String oldKey, String newKey)
	{
		String group = GraphicsModConfig.GROUP;
		String saved = manager.getConfiguration(group, oldKey);
		if (saved == null || manager.getConfiguration(group, newKey) != null) return;
		try
		{
			// No exact conversion exists across camera distances; use a moderate-zoom approximation.
			int pixels = Math.max(0, Math.min(20, Integer.parseInt(saved)));
			manager.setConfiguration(group, newKey, pixels * 3);
		}
		catch (NumberFormatException ex)
		{
			log.debug("Invalid saved lava edge width {}", oldKey, ex);
		}
	}

	private static void migrateLavaEdgeWidths(ConfigManager manager)
	{
		String group = GraphicsModConfig.GROUP;
		String oldIntensity = manager.getConfiguration(group, "graphicsModLavaEdgeIntensity");
		String normalizedReach = manager.getConfiguration(group, "graphicsModLavaEdgeReachNormalized");
		String oldReach = manager.getConfiguration(group, "graphicsModLavaEdgeReach");
		try
		{
			if (oldIntensity != null && manager.getConfiguration(group, "graphicsModLavaCrustWidthPixels") == null)
			{
				int value = Math.max(0, Math.min(100, Integer.parseInt(oldIntensity)));
				manager.setConfiguration(group, "graphicsModLavaCrustWidthPixels", Math.round(value * 0.04f));
			}
			if ((normalizedReach != null || oldReach != null) && manager.getConfiguration(group, "graphicsModLavaInnerWidthPixels") == null)
			{
				int reach = normalizedReach != null ? Integer.parseInt(normalizedReach)
					: LavaSettings.migrateEdgeReach(Integer.parseInt(oldReach));
				manager.setConfiguration(group, "graphicsModLavaInnerWidthPixels",
					Math.round(WaterSettings.scaled(reach, 1, 6, 20)));
			}
		}
		catch (NumberFormatException ex)
		{
			log.debug("Invalid saved lava edge settings", ex);
		}
	}

	private static void migrateLavaPercent(ConfigManager manager, String oldKey, java.util.function.IntUnaryOperator fromNormalized)
	{
		String group = GraphicsModConfig.GROUP;
		String target = oldKey + "Percent";
		if (manager.getConfiguration(group, target) != null) return;
		String normalized = manager.getConfiguration(group, oldKey + "Normalized");
		String legacy = manager.getConfiguration(group, oldKey);
		if (normalized == null && legacy == null) return;
		try
		{
			int value = normalized != null ? fromNormalized.applyAsInt(Integer.parseInt(normalized))
				: Math.max(0, Math.min(100, Integer.parseInt(legacy)));
			manager.setConfiguration(group, target, value);
		}
		catch (NumberFormatException ex)
		{
			log.debug("Invalid saved lava setting {}", oldKey, ex);
		}
	}

	private static void migrateLavaScale(ConfigManager manager, String oldKey, java.util.function.IntUnaryOperator convert)
	{
		String group = GraphicsModConfig.GROUP;
		String newKey = oldKey + "Normalized";
		String value = manager.getConfiguration(group, oldKey);
		if (value == null || manager.getConfiguration(group, newKey) != null) return;
		try
		{
			manager.setConfiguration(group, newKey, convert.applyAsInt(Integer.parseInt(value)));
		}
		catch (NumberFormatException ex)
		{
			log.debug("Invalid saved lava setting {}", oldKey, ex);
		}
	}

	private static void migrateWaterScale(ConfigManager manager, String oldKey, float min, float midpoint, float max)
	{
		String newKey = oldKey + "Normalized";
		if (manager.getConfiguration(GraphicsModConfig.GROUP, newKey) != null) return;
		String saved = manager.getConfiguration(GraphicsModConfig.GROUP, oldKey);
		if (saved == null) return;
		try
		{
			manager.setConfiguration(GraphicsModConfig.GROUP, newKey,
				WaterSettings.normalized(Float.parseFloat(saved), min, midpoint, max));
		}
		catch (NumberFormatException ex)
		{
			log.debug("Invalid saved water setting {}", oldKey, ex);
		}
	}

	private static void migrateWaterGroup(ConfigManager configManager, GraphicsModConfig config,
		String target, String... oldKeys)
	{
		if (configManager.getConfiguration(GraphicsModConfig.GROUP, target) != null)
		{
			return;
		}
		boolean found = false;
		boolean enabled = false;
		for (String key : oldKeys)
		{
			String value = configManager.getConfiguration(GraphicsModConfig.GROUP, key);
			if (value != null)
			{
				found = true;
				enabled |= Boolean.parseBoolean(value);
			}
			else
			{
				enabled |= config.legacyWaterObjectEdges();
			}
		}
		if (found)
		{
			configManager.setConfiguration(GraphicsModConfig.GROUP, target, enabled);
		}
	}
}
