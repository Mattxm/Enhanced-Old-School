/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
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

import java.awt.Color;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;
import static com.runelitegraphicsmod.GraphicsModPlugin.MAX_DISTANCE;
import static com.runelitegraphicsmod.GraphicsModPlugin.MAX_FOG_DEPTH;
import net.runelite.client.plugins.gpu.GpuPluginConfig.SyncMode;
import net.runelite.client.plugins.gpu.config.AntiAliasingMode;
import net.runelite.client.plugins.gpu.config.ColorBlindMode;
import net.runelite.client.plugins.gpu.config.UIScalingMode;

@ConfigGroup(GraphicsModConfig.GROUP)
public interface GraphicsModConfig extends Config
{
	String GROUP = "enhanced-old-school";
	int MAX_RENDER_THREADS = 15;
	int MAX_ROOF_PROXIMITY_DISTANCE = 16;
	String ROOF_PROXIMITY_DISTANCE = "graphicsModRoofProximityDistance";

	@ConfigSection(name = "General", description = "Graphics quality, frame rate, and accessibility.", position = 0, closedByDefault = true)
	String GENERAL = "graphicsModGeneralOptions";

	@ConfigSection(name = "Roofs", description = "Choose when roofs fade to reveal interiors.", position = 1, closedByDefault = true)
	String ROOFS = "graphicsModRoofOptions";

/* DEV_TOOLS_SECTION_START */
	String DEBUG = "graphicsModDebugOptions";
/* DEV_TOOLS_SECTION_END */

	@ConfigSection(name = "World", description = "Sky colors and map visibility.", position = 2, closedByDefault = true)
	String SKY_ATMOSPHERE = "graphicsModSkyOptions";

	@ConfigSection(name = "Fog", description = "Fog and fading at the edge of the map.", position = 3, closedByDefault = true)
	String FOG = "graphicsModFogOptions";

	@ConfigSection(name = "Tiles and Textures", description = "Terrain lighting and blending between tiles.", position = 4, closedByDefault = true)
	String TILE_SMOOTHING = "graphicsModTileOptions";

	@ConfigSection(
		name = "Ambient occlusion",
		description = "Soft shadows where scenery meets nearby surfaces.",
		position = 5,
		closedByDefault = true
	)
	String AMBIENT_OCCLUSION = "graphicsModAoOptions";

	@ConfigSection(name = "Rim lighting", description = "Highlights along silhouettes.", position = 6, closedByDefault = true)
	String RIM_LIGHTING = "graphicsModRimOptions";

	@ConfigSection(name = "Water", description = "Water appearance, waves, and shorelines.", position = 7, closedByDefault = true)
	String STYLIZED_WATER = "graphicsModWaterOptions";

	@ConfigSection(name = "Lava", description = "Lava color, lighting, and animation.", position = 8, closedByDefault = true)
	String LAVA = "graphicsModEnvironmentOptions";

	String ROOF_MODE = "graphicsModRoofMode";

	enum RoofMode
	{
		OFF("Off"),
		HOVER("Entry + hover"),
		PROXIMITY("Proximity"),
		PROXIMITY_HOVER("Proximity + hover");

		private final String label;

		RoofMode(String label)
		{
			this.label = label;
		}

		boolean usesProximity()
		{
			return this == PROXIMITY || this == PROXIMITY_HOVER;
		}

		boolean usesHover()
		{
			return this == HOVER || this == PROXIMITY_HOVER;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(keyName = ROOF_MODE, name = "Roof mode",
		description = "Choose when roofs fade to reveal interiors.", section = ROOFS, position = 0)
	default RoofMode roofMode()
	{
		return RoofMode.OFF;
	}

	@Range(min = 1, max = MAX_ROOF_PROXIMITY_DISTANCE)
	@Units(" tiles")
	@ConfigItem(keyName = ROOF_PROXIMITY_DISTANCE, name = "Proximity distance",
		description = "How close you must be for a roof to fade in a proximity mode.",
		section = ROOFS, position = 2)
	default int roofProximityDistanceTiles() { return 12; }

	@ConfigItem(keyName = "graphicsModRoofBlockInterfaceHover", name = "Interfaces block hover",
		description = "Ignore roof hover while your pointer is over the game interface.", section = ROOFS, position = 7)
	default boolean roofBlockInterfaceHover() { return true; }

	@Range(min = 0, max = 5000)
	@Units(" ms")
	@ConfigItem(keyName = "graphicsModRoofHoverDelay", name = "Minimum hover time",
		description = "How long to hover before a roof starts fading.", section = ROOFS, position = 6)
	default int roofHoverDelay() { return 0; }

	@Range(min = 1, max = 6)
	@Units(" px")
	@ConfigItem(keyName = "graphicsModRoofDitherSize", name = "Dither size",
		description = "Size of the dots in the roof fade.", section = ROOFS, position = 3)
	default int roofDitherSize()
	{
		return 2;
	}

	@Range(min = 0, max = 1000)
	@Units(" ms")
	@ConfigItem(keyName = "graphicsModRoofReturnDelay", name = "Roof return delay",
		description = "How long a roof stays faded before it returns.", section = ROOFS, position = 5)
	default int roofReturnDelay() { return 250; }

	@ConfigItem(keyName = "graphicsModRoofSynchronizedReturn", name = "Return roofs together",
		description = "Bring faded roofs back together after their return delays.", section = ROOFS, position = 8)
	default boolean roofSynchronizedReturn() { return true; }

	@ConfigItem(keyName = "graphicsModKeepDestinationRevealed", name = "Reveal destination",
		description = "Fade roofs over the tile you clicked to walk to.", section = ROOFS, position = 9)
	default boolean revealDestination() { return true; }

	@Range(min = 50, max = 5000)
	@Units(" ms")
	@ConfigItem(keyName = "graphicsModWholeRoofFadeTime", name = "Roof fade time",
		description = "How long a roof takes to fade out or return.", section = ROOFS, position = 4)
	default int wholeRoofFadeTime() { return 350; }

	enum RoofEasing
	{
		LINEAR("Linear"),
		EASE_IN("Ease in"),
		EASE_OUT("Ease out"),
		EASE_IN_OUT("Ease in/out");

		private final String label;

		RoofEasing(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}

		float apply(float progress)
		{
			switch (this)
			{
				case EASE_IN:
					return progress * progress;
				case EASE_OUT:
					return progress * (2f - progress);
				case EASE_IN_OUT:
					return progress * progress * (3f - 2f * progress);
				default:
					return progress;
			}
		}
	}

	@ConfigItem(keyName = "graphicsModRoofEasing", name = "Reveal easing",
		description = "Choose how the speed of the roof fade changes as it runs.", section = ROOFS, position = 1)
	default RoofEasing roofEasing() { return RoofEasing.EASE_IN_OUT; }

	@ConfigItem(keyName = "graphicsModSkyAtmosphere", name = "Enable Sky Gradient",
		description = "Blend the outdoor sky color from the horizon upward.", section = SKY_ATMOSPHERE, position = 0)
	default boolean skyAtmosphere()
	{
		return true;
	}

	String SKY_GRADIENT_STRENGTH = "graphicsModSkyGradientSigned";

	@Range(min = -100, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = SKY_GRADIENT_STRENGTH, name = "Gradient strength",
		description = "Negative values darken the sky above the horizon. Positive values brighten it.",
		section = SKY_ATMOSPHERE, position = 1)
	default int skyGradient()
	{
		return 75;
	}

	@ConfigItem(keyName = "graphicsModExperimentGapFiller", name = "Gap filler (experimental)",
		description = "Fill visible gaps around terrain and structures.",
		section = SKY_ATMOSPHERE, position = 4)
	default boolean experimentGapFiller() { return false; }

	@ConfigItem(keyName = "customSkyboxColors", name = "Use Custom Skybox Colors",
		description = "Use your saved sky colors for individual areas.",
		section = SKY_ATMOSPHERE, position = 5)
	default boolean customSkyboxColors() { return true; }

	@ConfigItem(keyName = "skyColorEditor", name = "Show sky color editor",
		description = "Edit sky colors from the sidebar.",
		section = SKY_ATMOSPHERE, position = 6)
	default boolean skyColorEditor() { return false; }

	@ConfigItem(keyName = "skyOverworldOverride", name = "Overworld sky color",
		description = "Default sky color outdoors.",
		section = SKY_ATMOSPHERE, position = 7)
	default Color skyOverworldOverride() { return new Color(0xADC9F8); }

	@ConfigItem(keyName = "skyCaveOverride", name = "Cave sky color",
		description = "Default sky color in caves.",
		section = SKY_ATMOSPHERE, position = 8)
	default Color skyCaveOverride() { return Color.BLACK; }



	@ConfigItem(keyName = "graphicsModEnableLava", name = "Enable Lava",
		description = "Use animated lava with bubbles and dark spots.", section = LAVA, position = 0)
	default boolean enableLava()
	{
		return true;
	}

	@ConfigItem(keyName = "graphicsModLavaTerrainShading", name = "Legacy lava terrain shading", description = "", hidden = true)
	default boolean legacyLavaTerrainShading() { return true; }

	@ConfigItem(keyName = "graphicsModRemoveLavaShadows", name = "Remove lava shadows",
		description = "Ignore terrain shadows on stylized lava.", section = LAVA, position = 1)
	default boolean removeLavaShadows() { return !legacyLavaTerrainShading(); }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaBubbleSizeUnified", name = "Lava bubble size",
		description = "Set the size of lava bubbles.", section = LAVA, position = 4)
	default int lavaBubbleSize() { return 25; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaBubbleSpeedNormalized", name = "Lava bubble speed",
		description = "Set how fast lava bubbles move. Set to 0% to pause them.", section = LAVA, position = 5)
	default int lavaBubbleSpeed() { return 50; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaBandSpread", name = "Lava banding spread",
		description = "Set the balance of bright and dark bands across each bubble.", section = LAVA, position = 6)
	default int lavaBandSpread() { return 50; }

	@ConfigItem(keyName = "graphicsModLavaEdgeEnabled", name = "Lava edge shading",
		description = "Add a darker border where lava meets land.", section = LAVA, position = 2)
	default boolean lavaEdgeEnabled() { return true; }

	@Range(min = 0, max = 128)
	@Units("units")
	@ConfigItem(keyName = "graphicsModLavaCrustWidthWorld", name = "[D] Lava crust band width",
		description = "Set the width of the outer crust along lava edges.", section = LAVA, position = 9, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default int lavaCrustWidthWorld() { return 3; }

	@Range(min = 0, max = 128)
	@Units("units")
	@ConfigItem(keyName = "graphicsModLavaInnerWidthWorld", name = "[D] Lava inner band width",
		description = "Set the width of the inner band along lava edges.", section = LAVA, position = 10, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default int lavaInnerWidthWorld() { return 12; }

	@Range(min = 0, max = 128)
	@Units("units")
	@ConfigItem(keyName = "graphicsModLavaEdgeSolidWorld", name = "[D] Lava solid edge width",
		description = "Set how far the solid part of the lava border extends.", section = LAVA, position = 11, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default int lavaEdgeSolidWorld() { return 2; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaEdgeFade", name = "[D] Lava edge fade",
		description = "Adjust how softly the lava border blends into the surface.", section = LAVA, position = 12, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default int lavaEdgeFade() { return 100; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaBrightnessNormalized", name = "Lava brightness",
		description = "Set how bright lava appears.", section = LAVA, position = 3)
	default int lavaBrightness() { return 50; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaDarkSpotFrequencyPercent", name = "Lava dark spot frequency",
		description = "Set how often dark spots appear. Set to 0% to hide them.", section = LAVA, position = 8)
	default int lavaDarkSpotFrequency() { return 10; }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModLavaBubbleCoveragePercent", name = "Lava bubble coverage",
		description = "Set how much lava is covered by bubbles. Set to 0% to hide them.", section = LAVA, position = 7)
	default int lavaBubbleCoverage() { return 75; }

	@ConfigItem(keyName = "graphicsModLavaCrustColor", name = "[D] Lava crust color",
		description = "Choose the color of the outer lava crust.", section = LAVA, position = 13, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default Color lavaCrustColor() { return new Color(0x472E1E); }

	@ConfigItem(keyName = "graphicsModLavaEdgeColor", name = "[D] Lava edge color",
		description = "Choose the color of the lava band inside the crust.", section = LAVA, position = 14, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default Color lavaEdgeColor() { return new Color(0x613C22); }

	@ConfigItem(keyName = "graphicsModStylizedWater", name = "Enable",
		description = "Use translucent water with shorelines and animated waves.", section = STYLIZED_WATER, position = 0)
	default boolean stylizedWater()
	{
		return true;
	}

	@ConfigItem(keyName = "graphicsModSimplifiedWater", name = "Legacy simplified water", description = "", hidden = true)
	default boolean legacySimplifiedWater() { return false; }

	@ConfigItem(keyName = "graphicsModWaterWaves", name = "Waves",
		description = "Show surface ripples and their highlights.",
		section = STYLIZED_WATER, position = 5)
	default boolean waterWaves() { return !legacySimplifiedWater(); }

	@Range(min = 0, max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModWaterMotionSpeed", name = "Water motion speed",
		description = "Set how fast surface ripples move. Set to 0% to pause them.",
		section = STYLIZED_WATER, position = 7)
	default int waterMotionSpeed() { return 50; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleIntensity", name = "[D] Wave intensity",
		description = "Set how strongly ripples and their highlights show.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 100)
	default int waterRippleIntensity() { return 150; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleFrequency", name = "[D] Wave frequency",
		description = "Set how close together ripples appear. Set to 0% to turn them off.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 101)
	default int waterRippleFrequency() { return 5; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleLength", name = "[D] Wave length",
		description = "Set how far each ripple stretches.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 102)
	default int waterRippleLength() { return 100; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleMinSize", name = "[D] Minimum wave size",
		description = "Set the smallest ripple size.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 103)
	default int waterRippleMinSize() { return 200; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleMaxSize", name = "[D] Maximum wave size",
		description = "Set the largest ripple size.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 104)
	default int waterRippleMaxSize() { return 250; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleBanding", name = "[D] Wave banding",
		description = "Set how sharply ripple shading steps between color bands.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 105)
	default int waterRippleBanding() { return 100; }

	@Range(min = 0, max = 1000)
	@ConfigItem(keyName = "waterRippleBandLayers", name = "[D] Wave band layers",
		description = "Set how many color bands ripples use. Set to 0 for smooth shading.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 106)
	default int waterRippleBandLayers() { return 2; }

	@Range(min = 3, max = 6)
	@ConfigItem(keyName = "waterRippleMinSides", name = "[D] Minimum wave sides",
		description = "Set the fewest sides a ripple can have.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 107)
	default int waterRippleMinSides() { return 4; }

	@Range(min = 3, max = 6)
	@ConfigItem(keyName = "waterRippleMaxSides", name = "[D] Maximum wave sides",
		description = "Set the most sides a ripple can have.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 108)
	default int waterRippleMaxSides() { return 6; }

	@Range(min = 0, max = 10000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleMerge", name = "[D] Wave merging",
		description = "Set how strongly overlapping ripples blend together.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 109)
	default int waterRippleMerge() { return 100; }

	@Range(min = 0, max = 1000)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "waterRippleHighlightSize", name = "[D] Peak highlight size",
		description = "Set the size of the bright spots on ripples.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 110)
	default int waterRippleHighlightSize() { return 100; }

	@ConfigItem(keyName = "graphicsModWaterTerrainShading", name = "Legacy water terrain shading", description = "", hidden = true)
	default boolean legacyWaterTerrainShading() { return false; }

	@ConfigItem(keyName = "graphicsModRemoveWaterShadows", name = "Remove water shadows",
		description = "Ignore terrain shadows on stylized water.", section = STYLIZED_WATER, position = 1)
	default boolean removeWaterShadows() { return !legacyWaterTerrainShading(); }

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModWaterOpacity", name = "Surface opacity",
		description = "Higher values make the water surface less transparent.", section = STYLIZED_WATER, position = 2)
	default int waterOpacity()
	{
		return 60;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModWaterOpaqueDepthNormalized", name = "Opaque depth",
		description = "Set how deep submerged objects can be before they disappear.", section = STYLIZED_WATER, position = 3)
	default int waterOpaqueDepth()
	{
		return 40;
	}

	@ConfigItem(keyName = "graphicsModWaterWhiteShoreline", name = "Waterline",
		description = "Trace the waterline along banks with a pale edge.", section = STYLIZED_WATER, position = 15)
	default boolean waterWhiteShoreline()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModShorelineIntensity", name = "Waterline intensity",
		description = "Set the brightness of the waterline.", section = STYLIZED_WATER, position = 16)
	default int shorelineIntensity()
	{
		return 10;
	}

	@Range(min = 1, max = 12)
	@Units(" px")
	@ConfigItem(keyName = "graphicsModShorelineWidth", name = "[D] Waterline width",
		description = "Set how wide the waterline appears on screen.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 120)
	default int shorelineWidth()
	{
		return 4;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModShorelineSoftness", name = "[D] Waterline softness",
		description = "Set how softly the waterline fades into the water.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 121)
	default int shorelineSoftness()
	{
		return 75;
	}

	@ConfigItem(keyName = "graphicsModWaterObjectEdges", name = "Legacy object waterlines", description = "", hidden = true)
	default boolean legacyWaterObjectEdges()
	{
		return true;
	}

	@ConfigItem(keyName = "graphicsModWaterObjectWaterlines", name = "Object waterlines",
		description = "Draw waterlines around scenery that meets the water.", section = STYLIZED_WATER, position = 19)
	default boolean waterObjectWaterlines()
	{
		return legacyWaterObjectEdges();
	}

	@ConfigItem(keyName = "graphicsModWaterActorWaterlines", name = "Player and NPC waterlines",
		description = "Draw waterlines around players and NPCs in water.", section = STYLIZED_WATER, position = 20)
	default boolean waterActorWaterlines()
	{
		return legacyWaterObjectEdges();
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModWaterHighlightIntensityNormalized", name = "Surface sheen",
		description = "Set the brightness of the highlights on the water.", section = STYLIZED_WATER, position = 12)
	default int waterHighlightIntensity()
	{
		return 50;
	}

	@ConfigItem(keyName = "graphicsModWaterBackdropDebug", name = "[D] Debug water coverage",
		description = "Color shallow water green, submerged objects cyan, and other water magenta.",
		section = DEBUG, position = 0, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean waterBackdropDebug()
	{
		return false;
	}

	@ConfigItem(keyName = "graphicsModGapDiagnostics", name = "[D] Review nearby ground holes",
		description = "Log nearby terrain around gaps. Toggle on again for another capture.",
		section = DEBUG, position = 7, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean gapDiagnostics() { return false; }

	@ConfigItem(keyName = "graphicsModShorelineDiagnostics", name = "[D] Log nearby shorelines",
		description = "Log nearby water tiles and shoreline details. Toggle on again for another capture.",
		section = DEBUG, position = 5, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean shorelineDiagnostics() { return false; }

	@ConfigItem(keyName = "waterlineExcludedObjects", name = "[D] Waterline excluded objects",
		description = "Comma-separated object IDs that should not produce waterlines.",
		section = DEBUG, position = 9, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default String waterlineExcludedObjects() { return "60452, 60453, 60454"; }

	@ConfigItem(keyName = "gpuComparisonMode", name = "[D] GPU comparison mode",
		description = "Disable enhanced effects and rebuild the scene for an internal renderer baseline.",
		section = DEBUG, position = 10, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean gpuComparisonMode() { return false; }

	@ConfigItem(keyName = "rendererProfile", name = "[D] Log renderer performance",
		description = "Log frame, GPU pass, roof, and scene upload timings in debug logs.",
		section = DEBUG, position = 11, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean rendererProfile() { return false; }

	enum WaterProfileMode
	{
		NORMAL, NO_TRANSMISSION, NO_SHALLOWS, NO_WATERLINES, NO_RIPPLES
	}

	@ConfigItem(keyName = "waterProfileMode", name = "[D] Water profile variant",
		description = "Temporarily disable one water effect while renderer profiling is enabled.",
		section = DEBUG, position = 12, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default WaterProfileMode waterProfileMode() { return WaterProfileMode.NORMAL; }

	@ConfigItem(keyName = "graphicsModRoofVisibilityDebug", name = "[D] Debug roof visibility",
		description = "Log changes to roof visibility.",
		section = DEBUG, position = 1, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean roofVisibilityDebug() { return false; }

	@ConfigItem(keyName = "graphicsModSkyRegionsDebug", name = "[D] Show sky regions on map",
		description = "Show sky regions on the world map. Hover over one to see its name.",
		section = DEBUG, position = 6, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean skyRegionsDebug() { return false; }

	@ConfigItem(keyName = "graphicsModDebugRoofTarget", name = "[D] Show camera target",
		description = "Mark where the camera checks for roofs.", section = DEBUG, position = 2,
		hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean debugRoofTarget() { return false; }

	@ConfigItem(keyName = "graphicsModDebugRoofTraces", name = "[D] Show roof traces",
		description = "Show the paths used to check for roofs with the camera and mouse.", section = DEBUG, position = 3,
		hidden = !BuildInfo.DEVELOPER_TOOLS)
	default boolean debugRoofTraces() { return false; }


	@ConfigItem(keyName = "graphicsModWaterShorelineBridge", name = "Shoreline",
		description = "Tint shallow water near the shore.",
		section = STYLIZED_WATER, position = 25)
	default boolean waterShorelineShallows()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModShallowsIntensity", name = "Shoreline intensity",
		description = "Set how strongly shallow water is tinted near shore.",
		section = STYLIZED_WATER, position = 26)
	default int shallowsIntensity()
	{
		return 25;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModShallowsDepthNormalized", name = "[D] Shoreline depth",
		description = "Set how quickly the shore tint fades as water gets deeper.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 122)
	default int shallowsDepth()
	{
		return 0;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModShallowsReachNormalized", name = "[D] Shoreline reach",
		description = "Set how far the shore tint extends into the water.",
		section = STYLIZED_WATER, hidden = !BuildInfo.DEVELOPER_TOOLS, position = 123)
	default int shallowsReach()
	{
		return 25;
	}

	String WATER_BRIGHTNESS = "graphicsModWaterBrightnessRecentered";

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = WATER_BRIGHTNESS, name = "Water brightness",
		description = "Set how bright water appears.", section = STYLIZED_WATER, position = 4)
	default int waterBrightness()
	{
		return 50;
	}

	@Range(
		max = MAX_DISTANCE
	)

	@ConfigItem(
		keyName = "drawDistance",
		name = "Draw distance",
		description = "Set how far into the world you can see.",
		section = GENERAL,
		position = 1
	)
	default int drawDistance()
	{
		return 50;
	}

	@ConfigItem(
		keyName = "hideUnrelatedMaps",
		name = "Hide unrelated maps",
		description = "Hide nearby map areas that are outside your current location.",
		section = SKY_ATMOSPHERE,
		position = 3
	)
	default boolean hideUnrelatedMaps()
	{
		return true;
	}

	@Range(
		max = 5
	)
	@ConfigItem(
		keyName = "expandedMapLoadingChunks",
		name = "Extended map loading",
		description = "Load more map tiles around you. Higher values can increase loading time.",
		section = GENERAL,
		position = 3
	)
	default int expandedMapLoadingZones()
	{
		return 3;
	}

	@ConfigItem(
		keyName = "smoothBanding",
		name = "Remove color banding",
		description = "Smooth visible steps between shades on surfaces.",
		section = GENERAL,
		position = 4
	)
	default boolean smoothBanding()
	{
		return true;
	}

	@ConfigItem(
		keyName = "antiAliasingMode",
		name = "Anti-aliasing",
		description = "Smooth jagged edges on objects and terrain.",
		section = GENERAL,
		position = 5
	)
	default AntiAliasingMode antiAliasingMode()
	{
		return AntiAliasingMode.MSAA_2;
	}

	@ConfigItem(
		keyName = "uiScalingMode",
		name = "UI scaling mode",
		description = "Choose how the interface is scaled in stretched mode.",
		section = GENERAL,
		position = 6
	)
	default UIScalingMode uiScalingMode()
	{
		return UIScalingMode.HYBRID;
	}

	@Range(
		max = MAX_FOG_DEPTH
	)
	@ConfigItem(
		keyName = "fogDepth",
		name = "Fog depth",
		description = "Set how far fog extends inward from the edge of the scene. Set to 0 to turn it off.",
		section = FOG,
		position = 0
	)
	default int fogDepth()
	{
		return 16;
	}




	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModFogOpacity", name = "Fog opacity",
		description = "Set how strongly fog covers the scene.", section = FOG, position = 6)
	default int fogOpacity()
	{
		return 25;
	}


	@Range(min = 0, max = 16)
	@Units(" tiles")
	@ConfigItem(keyName = "graphicsModSkyFadeDepth", name = "Sky edge fade",
		description = "Set how far the scene fades into the sky at the map edge.",
		section = FOG, position = 8)
	default int skyFadeDepth()
	{
		return 4;
	}


	@Range(
		min = 0,
		max = 16
	)
	@ConfigItem(
		keyName = "anisotropicFilteringLevel",
		name = "Anisotropic filtering",
		description = "Keep textures sharper when viewed at an angle.",
		section = GENERAL,
		position = 8
	)
	default int anisotropicFilteringLevel()
	{
		return 1;
	}

	@ConfigItem(
		keyName = "colorBlindMode",
		name = "Colorblindness correction",
		description = "Choose a color adjustment for your type of color vision.",
		section = GENERAL,
		position = 9
	)
	default ColorBlindMode colorBlindMode()
	{
		return ColorBlindMode.NONE;
	}

	@Range(
		min = 0,
		max = 100
	)
	@ConfigItem(
		keyName = "colorBlindIntensity",
		name = "Colorblindness intensity",
		description = "Set the strength of the color adjustment.",
		section = GENERAL,
		position = 10
	)
	default int colorBlindIntensity()
	{
		return 100;
	}

	String BRIGHT_TEXTURES_STRENGTH = "graphicsModBrightTexturesStrength";

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = BRIGHT_TEXTURES_STRENGTH,
		name = "Bright textures",
		description = "Lighten standard textured surfaces.",
		section = TILE_SMOOTHING,
		position = 2
	)
	default int brightTexturesStrength()
	{
		return 25;
	}

	@ConfigItem(
		keyName = "unlockFps",
		name = "Unlock FPS",
		description = "Let the game render above 50 FPS.",
		section = GENERAL,
		position = 12
	)
	default boolean unlockFps()
	{
		return true;
	}

	@ConfigItem(
		keyName = "vsyncMode",
		name = "Vsync mode",
		description = "Sync frames with your display to reduce screen tearing.",
		section = GENERAL,
		position = 13
	)
	default SyncMode syncMode()
	{
		return SyncMode.OFF;
	}

	@ConfigItem(
		keyName = "fpsTarget",
		name = "FPS target",
		description = "Set the frame rate limit when FPS is unlocked and Vsync is off.",
		section = GENERAL,
		position = 14
	)
	@Range(
		min = 1,
		max = 999
	)
	default int fpsTarget()
	{
		return 60;
	}

	@ConfigItem(
		keyName = "removeVertexSnapping",
		name = "Remove vertex snapping",
		description = "Smooth the stepped motion in most model animations.",
		section = GENERAL,
		position = 15
	)
	default boolean removeVertexSnapping()
	{
		return true;
	}

	@ConfigItem(
		keyName = "numThreads",
		name = "Threads",
		description = "Set how many extra CPU threads prepare models for rendering.",
		section = GENERAL,
		position = 16
	)
	@Range(min = 0, max = MAX_RENDER_THREADS)
	default int numThreads()
	{
		return 3;
	}

	@ConfigItem(
		keyName = "graphicsModDarkTileCorrection",
		name = "Dark tile correction",
		description = "Lighten heavily shaded terrain.",
		section = TILE_SMOOTHING,
		position = 0
	)
	default boolean darkTileCorrection()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "graphicsModShadowLift",
		name = "Shadow lift",
		description = "Set how much dark tile correction brightens shadows.",
		section = TILE_SMOOTHING,
		position = 1
	)
	default int shadowLift()
	{
		return 25;
	}

	@ConfigItem(
		keyName = "graphicsModLandSmoothingEnabled",
		name = "Smooth land tiles",
		description = "Blend colors across nearby land tiles.",
		section = TILE_SMOOTHING,
		position = 3
	)
	default boolean landSmoothingEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "graphicsModWaterSmoothingEnabled",
		name = "Smooth water tiles",
		description = "Blend colors where different water tiles meet.",
		section = TILE_SMOOTHING,
		position = 4
	)
	default boolean waterSmoothingEnabled()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "graphicsModTerrainSmoothing",
		name = "Smoothing strength",
		description = "Set how strongly neighboring tiles blend.",
		section = TILE_SMOOTHING,
		position = 5
	)
	default int terrainSmoothing()
	{
		return 50;
	}


	@ConfigItem(
		keyName = "graphicsModAmbientOcclusion",
		name = "Enable",
		description = "Add soft shadows where scenery meets nearby surfaces.",
		section = AMBIENT_OCCLUSION,
		position = 0
	)
	default boolean ambientOcclusionEnabled()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "graphicsModAmbientOcclusionStrength",
		name = "Intensity",
		description = "Set how dark contact shadows appear.",
		section = AMBIENT_OCCLUSION,
		position = 1
	)
	default int ambientOcclusionStrength()
	{
		return 75;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "graphicsModAoSoftness", name = "Softness",
		description = "Set how soft the edges of contact shadows appear.",
		section = AMBIENT_OCCLUSION, position = 2
	)
	default int ambientOcclusionSoftness()
	{
		return 50;
	}

	@ConfigItem(
		keyName = "graphicsModAoGameObjects", name = "World objects",
		description = "Include trees, furniture, and other scenery in contact shadows.",
		section = AMBIENT_OCCLUSION, position = 3
	)
	default boolean aoGameObjects()
	{
		return true;
	}

	@ConfigItem(
		keyName = "graphicsModAoWalls", name = "Walls and boundaries",
		description = "Include walls and fences in contact shadows.",
		section = AMBIENT_OCCLUSION, position = 4
	)
	default boolean aoWalls()
	{
		return true;
	}

	@ConfigItem(
		keyName = "graphicsModAoDecorations", name = "Wall decorations",
		description = "Include wall decorations in contact shadows.",
		section = AMBIENT_OCCLUSION, position = 5
	)
	default boolean aoDecorations()
	{
		return true;
	}

	@ConfigItem(
		keyName = "graphicsModAoGroundDecorations", name = "Ground decorations",
		description = "Include grass and other ground decorations in contact shadows.",
		section = AMBIENT_OCCLUSION, position = 6
	)
	default boolean aoGroundDecorations()
	{
		return true;
	}

	@ConfigItem(keyName = "graphicsModRimLighting", name = "Scenery and terrain",
		description = "Highlight the edges of scenery and terrain.",
		section = RIM_LIGHTING, position = 0)
	default boolean rimLightingEnabled()
	{
		return true;
	}

	@ConfigItem(keyName = "graphicsModRimActors", name = "Players and NPCs",
		description = "Highlight the edges of players and NPCs.",
		section = RIM_LIGHTING, position = 1)
	default boolean rimActors()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "graphicsModRimIntensity", name = "Intensity", description = "Set how bright the edge highlights appear.",
		section = RIM_LIGHTING, position = 2)
	default int rimLightingStrength()
	{
		return 50;
	}

	@Range(min = 1, max = 4)
	@Units(" px")
	@ConfigItem(keyName = "graphicsModRimWidth", name = "Width",
		description = "Set how wide the edge highlights appear on screen.",
		section = RIM_LIGHTING, position = 3)
	default int rimLightingWidth()
	{
		return 2;
	}

	@Range(min = 0, max = MAX_DISTANCE - 1)
	@Units(" tiles")
	@ConfigItem(keyName = "graphicsModRimTerrainGap", name = "[D] Terrain gap",
		description = "Set how much space terrain needs beside land or water before its edge highlight appears.",
		section = RIM_LIGHTING, position = 7, hidden = !BuildInfo.DEVELOPER_TOOLS)
	default int rimTerrainGap()
	{
		return 3;
	}


}
