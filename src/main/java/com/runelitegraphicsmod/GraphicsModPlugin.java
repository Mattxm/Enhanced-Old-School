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

import com.google.common.base.Stopwatch;
import com.google.common.primitives.Ints;
import com.google.gson.Gson;
import java.io.IOException;
import com.google.inject.Provides;
import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.Image;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.FloatProjection;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.MenuEntry;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.api.Projection;
import net.runelite.api.Renderable;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.Scene;
import net.runelite.api.TextureProvider;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.PreMapLoad;
import net.runelite.api.events.PostClientTick;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.api.hooks.DrawCallbacks;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.callback.RenderCallbackManager;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.gpu.GpuPlugin;
import net.runelite.client.plugins.gpu.GpuPluginConfig.SyncMode;
import net.runelite.client.plugins.gpu.Mat4;
import net.runelite.client.plugins.gpu.config.AntiAliasingMode;
import net.runelite.client.plugins.gpu.config.UIScalingMode;
import net.runelite.client.plugins.gpu.template.Template;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.DrawManager;
import net.runelite.rlawt.AWTContext;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import static org.lwjgl.opengl.GL33C.*;
import static org.lwjgl.opengl.GL43C.GL_DEBUG_SOURCE_API;
import static org.lwjgl.opengl.GL43C.GL_DEBUG_TYPE_OTHER;
import static org.lwjgl.opengl.GL43C.GL_DEBUG_TYPE_PERFORMANCE;
import static org.lwjgl.opengl.GL43C.glDebugMessageControl;
import static org.lwjgl.opengl.GL45C.GL_ZERO_TO_ONE;
import static org.lwjgl.opengl.GL45C.glClipControl;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.GLUtil;
import org.lwjgl.system.Callback;
import org.lwjgl.system.Configuration;

@PluginDescriptor(
	name = "Enhanced Old School",
	description = "Custom water, sky, terrain, fog, roof fading, and lighting effects for RuneLite.",
	internalName = "enhanced-old-school",
	tags = {"fog", "draw distance"},
	conflicts = {"GPU", "117 HD"},
	enabledByDefault = false,
	loadInSafeMode = false
)
@Slf4j
public class GraphicsModPlugin extends Plugin implements DrawCallbacks
{
	static final int MAX_DISTANCE = 184;
	static final int MAX_FOG_DEPTH = 100;
	static final int SCENE_OFFSET = (Constants.EXTENDED_SCENE_SIZE - Constants.SCENE_SIZE) / 2; // offset for sxy -> msxy
	// The game's Agility Helper maps HELPER_AGILITY_CURRENT_COURSE to a name with this enum.
	private static final int AGILITY_COURSE_NAMES = 3507;
	static final long ROOFTOP_GAP_GRACE_NANOS = 3_000_000_000L;
	private static final int UNIFORM_BUFFER_SIZE = 5 * Float.BYTES;
	private static final int NUM_ZONES = Constants.EXTENDED_SCENE_SIZE >> 3;
	private static final int MAX_WORLDVIEWS = 4096;

	@Inject
	private Client client;

	@Inject
	private Gson gson;

	@Inject
	private ClientUI clientUI;

	@Inject
	private ClientThread clientThread;

	@Inject
	private GraphicsModConfig config;

	@Inject
	private TextureManager textureManager;

	@Inject
	private RegionManager regionManager;
	@Inject
	private SkyColorEditor skyColorEditor;

	@Inject
	private DrawManager drawManager;

	@Inject
	private RenderCallbackManager renderCallbackManager;

	private Canvas canvas;
	private AWTContext awtContext;
	private Callback debugCallback;

	private boolean lwjglInitted = false;
	private GLCapabilities glCapabilities;

	static final Shader PROGRAM = new Shader()
		.add(GL_VERTEX_SHADER, "vert.glsl")
		.add(GL_FRAGMENT_SHADER, "frag.glsl");

	private static final Shader SKY_PROGRAM = new Shader()
		.add(GL_VERTEX_SHADER, "vertao.glsl")
		.add(GL_FRAGMENT_SHADER, "fragsky.glsl");
	private static final Shader GAP_BACKGROUND_PROGRAM = new Shader()
		.add(GL_VERTEX_SHADER, "vertgap_background.glsl")
		.add(GL_FRAGMENT_SHADER, "fraggap_background.glsl");

	static final Shader UI_PROGRAM = new Shader()
		.add(GL_VERTEX_SHADER, "vertui.glsl")
		.add(GL_FRAGMENT_SHADER, "fragui.glsl");

	static int glProgram;
	private int glUiProgram;

	private int interfaceTexture;
	private int interfacePbo;

	private int glSkyProgram;
	private int uniSkyHorizon, uniSkyGradient, uniSkyView;
	private int vaoUiHandle;
	private int vboUiHandle;

	private int fboScene;
	private boolean sceneFboValid;
	private boolean drawingRootScene;
	private int sceneWidth, sceneHeight;
	private int rboColorBuffer;
	private int rboDepthBuffer;
	private int rboSceneSurface;
	private int sceneSurfaceTexture;
	private int sceneSamples;
	private boolean lastSurfaceRequested;
	private final float[] sceneClearColor = {0, 0, 0, 1};
	private static final int[] EMPTY_SURFACE = new int[4];
	private static final int[] SCENE_WITH_SURFACE = {GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1};
	private final SceneEffects sceneEffects = new SceneEffects();
	private final WaterBackdrop waterBackdrop = new WaterBackdrop();
	private final RendererProfile rendererProfile = new RendererProfile();
	private final ArrayList<WaterZone> waterZones = new ArrayList<>();
	private int waterZoneCount;
	private boolean drawStylizedWater;
	private boolean drawGapBackground;
	private int glGapBackgroundProgram, uniGapBackgroundProjection, uniGapBackgroundBounds, uniGapBackgroundBase;
	private final int[] gapBackgroundZones = new int[NUM_ZONES * NUM_ZONES];
	private int gapBackgroundZoneCount;
	private final float[] gapBackgroundBounds = new float[4];
	private float[] gapBackgroundProjection;
	private boolean waterTransmits;
	private boolean waterProfileTransmission;
	private boolean captureWaterBackdropColor;

	private int textureArrayId;
	private float[] textureAnimations;

	private final GLBuffer glUniformBuffer = new GLBuffer("uniform buffer");

	private int lastCanvasWidth;
	private int lastCanvasHeight;
	private AntiAliasingMode lastAntiAliasingMode;
	private int lastAnisotropicFilteringLevel = -1;

	private FloatBuffer uniformBuffer;

	private int cameraYaw, cameraPitch;

	static class RenderThread
	{
		VAOList vaoO, vaoA;
		float[] tmp = new float[3];
		ModelUploader modelUploader;
	}

	private RenderThread[] rts;

	private SceneUploader clientUploader, mapUploader;

	static class SceneContext
	{
		final float[] projection = Mat4.identity();
		final float[] waterProjection = new float[16];

		final int sizeX, sizeZ;
		Zone[][] zones;
		Scene scene;
		private RoofMesh.Index roofIndex;
		private volatile RegionManager.Area visibleRegion;
		private RegionManager.Area gapRegion;
		private RegionManager.Mapping areaMapping;

		private int cameraX, cameraY, cameraZ;
		private int minLevel, level, maxLevel;
		private Set<Integer> hideRoofIds;

		SceneContext(int sizeX, int sizeZ)
		{
			this.sizeX = sizeX;
			this.sizeZ = sizeZ;
			zones = new Zone[sizeX][sizeZ];
			for (int x = 0; x < sizeX; ++x)
			{
				for (int z = 0; z < sizeZ; ++z)
				{
					zones[x][z] = new Zone();
				}
			}
		}

		SceneContext(Scene scene, Zone[][] zones)
		{
			this.scene = scene;
			this.zones = zones;
			sizeX = zones.length;
			sizeZ = sizeX == 0 ? 0 : zones[0].length;
		}

		void free()
		{
			for (int x = 0; x < sizeX; ++x)
			{
				for (int z = 0; z < sizeZ; ++z)
				{
					zones[x][z].free();
				}
			}
		}

		RoofMesh.Index roofIndex()
		{
			if (roofIndex == null) roofIndex = new RoofMesh.Index(zones);
			return roofIndex;
		}
	}

	SceneContext context(Scene scene)
	{
		int wvid = scene.getWorldViewId();
		SceneContext context = wvid == WorldView.TOPLEVEL ? root : subs[wvid];
		return context != null && context.scene == scene ? context : null;
	}

	private SceneContext drawContext(Scene scene)
	{
		return drawingRootScene ? context(scene) : null;
	}

	SceneContext context(WorldView wv)
	{
		int wvid = wv.getId();
		if (wvid == WorldView.TOPLEVEL)
		{
			return root;
		}
		return subs[wvid];
	}

	private SceneContext root;
	private SceneContext[] subs;
	// The client thread owns the pending scenes. The loader publishes Java buffers by setting ready.
	private final Map<Integer, SceneUpload> sceneUploads = new HashMap<>();
	private boolean sceneReloadRequested;
	private volatile WorldPoint areaPlayerPosition;
	private Scene areaPlayerScene;

	private static final class SceneUpload
	{
		final Scene scene;
		final int generation;
		final Set<Zone> reused = new HashSet<>();
		final Map<Integer, Integer> roofChanges = new HashMap<>();
		volatile boolean cancelled;
		volatile boolean ready;
		SceneContext previousContext;
		SceneUploader uploader;
		Zone[][] zones;
		Zone.Geometry[][] geometry;
		RegionManager.Area visibleRegion;
		RegionManager.Area gapRegion;
		RegionManager.Mapping areaMapping;

		SceneUpload(Scene scene, int generation)
		{
			this.scene = scene;
			this.generation = generation;
		}

		void freeNewZones()
		{
			if (zones == null) return;
			for (Zone[] row : zones)
			{
				for (Zone zone : row)
				{
					if (zone != null && !reused.contains(zone)) zone.free();
				}
			}
		}
	}

	// Uniforms
	private int uniUseFog;
	private int uniFogColor;
	private int uniFogDepth;
	private int uniFogOpacity, uniSkyFadeDepth, uniSkyColor;
	private int uniFogBounds;
	private int uniSmoothBanding;
	private int uniWorldProj;
	static int uniEntityProj;
	static int uniEntityTint;
	private int uniBrightness;
	private int uniTerrainShadowLift;
	private int uniLandSmoothing;
	private int uniLavaEnabled, uniLavaTime, uniLavaSize, uniLavaMinSize, uniLavaBandSpread;
	private int uniLavaEdgeCrustColor, uniLavaEdgeColor, uniLavaEdgeSolidWorld;
	private int uniLavaEdgeStyle, uniLavaBrightness, uniLavaDarkSpotFrequency, uniLavaBubbleCoverage, uniLavaTerrainShading;
	private long lastLavaFrameNanos;
	private double lavaPhase;
	private int uniWaterSmoothing;
	private int uniWaterPass, uniWaterOpacity, uniWaterOpaqueDepth, uniWaterView, uniWaterDepthDecode, uniWaterAnimationTime;
	private int uniWaterCopyBounds;
	private int uniWaterCopyCount;
	private int uniWaterViewHorizontal;
	private int uniWaterHighlightIntensity;
	private int uniWaterRippleStyle, uniWaterRippleSize, uniWaterRippleBandLayers, uniWaterRippleSides, uniWaterRippleMerge, uniWaterRippleHighlightSize;
	private int uniWaterOrigin;
	private int uniWaterBackdropDebug;
	private int uniWaterProfileTransmission;
	private int uniShallowsStyle;
	private int uniShallowsBands;
	private int uniWaterBrightness, uniWaterTerrainShading;
	private long lastWaterFrameNanos;
	// Whole repeats of the coastal crest sequence and the surface ripple animation.
	private static final double WATER_ANIMATION_PERIOD = 30720.0;
	private double waterSurfaceTime;
	private int uniWaterWhiteShoreline, uniWaterlineTypes, uniShorelineStyle;
	private int uniShorelineHasSegments, uniShorelineViewport;
	private int uniTex;
	private int uniTexSourceDimensions;
	private int uniTexTargetDimensions;
	private int uniUiAlphaOverlay;
	private int uniTextures;
	private int uniTextureAnimations;
	private int uniBlockMain;
	private int uniTextureLightMode;
	private int uniTick;
	private int uniColorblindIntensity;
	private int uniUiColorblindIntensity;
	static int uniBase;
	static int uniDitherRoof;
	static int uniRoofOpening;
	private static final int ROOF_CAMERA_TARGET_HEIGHT = 150;
	private static final int ROOF_CAMERA_PROBE_RADIUS = 0;
	private int uniRoofDitherSize;
	private final RoofOpening roofOpening = new RoofOpening();
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private RoofTraceOverlay roofTraceOverlay;
	@Inject
	private GapDiagnosticOverlay gapDiagnosticOverlay;
	@Inject
	private SkyRegionMapOverlay skyRegionMapOverlay;
	private RoofFlagOverrides roofFlagOverrides;
	private Scene roofModeScene;
	private Scene objectHoverScene;
	private Point interfaceHoverMouse;
	private boolean interfaceHovered;
	private Point objectHoverMouse;
	private int objectHoverPlane, objectHoverRoofId;
	private int previousRoofMode;
	private int appliedRoofMode;
	private volatile int nativeRoofOverride;
	private boolean traceWindmill;
	private volatile String windmillDraw;
	private String lastWindmillDraw;
	private volatile int agilityCourse;
	private boolean rooftopCourse;
	private volatile boolean rooftopTraversal;
	private WorldPoint lastRooftopPosition;
	private long lastRooftopNanos;
	private volatile int nativeHideRoofs;
	private long nextRoofDebugSample;
	private String lastRoofDebugSnapshot;
	private Map<Integer, String> lastRoofTransitions = Map.of();
	private LocalPoint lastRoofDebugDestination;

	static final float[] IDENTITY = Mat4.identity();
	private volatile int rendererGeneration;

	@Inject
	private ConfigManager configManager;

	@Override
	protected void startUp()
	{
		AoObjectType.setWaterlineExcluded(config.waterlineExcludedObjects());
		ConfigMigrations.importGpuSettings(configManager, config);
		skyColorEditor.climateProfileChanged();
		skyColorEditor.setEnabledInSidebar(config.skyColorEditor());
		if (BuildInfo.DEVELOPER_TOOLS)
		{
			overlayManager.add(roofTraceOverlay);
			overlayManager.add(gapDiagnosticOverlay);
			overlayManager.add(skyRegionMapOverlay);
			skyRegionMapOverlay.start();
		}
		try
		{
			roofFlagOverrides = RoofFlagOverrides.load(gson);
		}
		catch (IOException | RuntimeException ex)
		{
			roofFlagOverrides = null;
			log.warn("Unable to load RuneLite roof overrides; some roof groups may be incomplete", ex);
		}
		int generation = ++rendererGeneration;
		clientThread.invoke(() ->
		{
			if (rendererGeneration != generation)
			{
				return true;
			}

			try
			{
				if (client.getDrawCallbacks() != null)
				{
					throw new IllegalStateException("Another renderer already owns the RuneLite draw callbacks");
				}

				fboScene = -1;
				textureArrayId = -1;
				lastAnisotropicFilteringLevel = -1;

				AWTContext.loadNatives();

				canvas = client.getCanvas();

				synchronized (canvas.getTreeLock())
				{
					if (!canvas.isValid())
					{
						return false;
					}

					awtContext = new AWTContext(canvas);
					awtContext.configurePixelFormat(0, 0, 0);
				}

				root = new SceneContext(NUM_ZONES, NUM_ZONES);
				subs = new SceneContext[MAX_WORLDVIEWS];
				rts = new RenderThread[configuredRenderThreads() + 1];
				for (int i = 0; i < rts.length; ++i)
				{
					var rt = rts[i] = new RenderThread();
					rt.modelUploader = new ModelUploader();
				}
				clientUploader = new SceneUploader(renderCallbackManager, config);
				mapUploader = new SceneUploader(renderCallbackManager, config);

				awtContext.createGLContext();

				canvas.setIgnoreRepaint(true);

				// lwjgl defaults to lwjgl- + user.name, but this breaks if the username would cause an invalid path
				// to be created.
				Configuration.SHARED_LIBRARY_EXTRACT_DIRECTORY.set("lwjgl-rl");

				glCapabilities = GL.createCapabilities();

				log.info("Using device: {}", glGetString(GL_RENDERER));
				log.info("Using driver: {}", glGetString(GL_VERSION));

				if (!glCapabilities.OpenGL33)
				{
					throw new RuntimeException("OpenGL 3.3 is required but not available");
				}

				lwjglInitted = true;

				checkGLErrors();
				if (log.isDebugEnabled() && glCapabilities.glDebugMessageControl != 0)
				{
					debugCallback = GLUtil.setupDebugMessageCallback();
					if (debugCallback != null)
					{
						// [LWJGL] OpenGL debug message
						//	ID: 0x20071
						//	Source: API
						//	Type: OTHER
						//	Severity: NOTIFICATION
						//	Message: Buffer detailed info: Buffer object 2 (bound to GL_PIXEL_UNPACK_BUFFER_ARB, usage hint is GL_STREAM_DRAW) has been mapped WRITE_ONLY in SYSTEM HEAP memory (fast).
						glDebugMessageControl(GL_DEBUG_SOURCE_API, GL_DEBUG_TYPE_OTHER,
							GL_DONT_CARE, 0x20071, false);

						// [LWJGL] OpenGL debug message
						//	ID: 0x20052
						//	Source: API
						//	Type: PERFORMANCE
						//	Severity: MEDIUM
						//	Message: Pixel-path performance warning: Pixel transfer is synchronized with 3D rendering.
						glDebugMessageControl(GL_DEBUG_SOURCE_API, GL_DEBUG_TYPE_PERFORMANCE,
							GL_DONT_CARE, 0x20052, false);
					}
				}

				initBuffers();
				initVao();
				initProgram();
				initInterfaceTexture();
				if (glCapabilities.OpenGL45)
				{
					glClipControl(GL_LOWER_LEFT, GL_ZERO_TO_ONE); // 1 near 0 far
				}

				client.setDrawCallbacks(this);
				setupSyncMode();
				setupGpuFlags();
				client.setExpandedMapLoading(config.expandedMapLoadingZones());

				// force rebuild of main buffer provider to enable alpha channel
				client.resizeCanvas();

				lastCanvasWidth = lastCanvasHeight = -1;
				sceneWidth = sceneHeight = -1;
				lastAntiAliasingMode = null;
				sceneFboValid = false;

				if (client.getGameState() == GameState.LOGGED_IN)
				{
					startupWorldLoad();
				}

				checkGLErrors();
				log.info("Enhanced Old School renderer initialized");
			}
			catch (Throwable e)
			{
				log.error("Error starting Enhanced Old School renderer", e);

				stopRenderer();
			}
			return true;
		});
	}

	private void returnRenderingToRuneLite(int generation, boolean recoveringScene)
	{
		clientThread.invokeLater(() ->
		{
			if (rendererGeneration == generation && client.getDrawCallbacks() == this
				&& (!recoveringScene || sceneReloadRequested))
			{
				stopRenderer();
			}
		});
	}

	private void setupGpuFlags()
	{
		int threads = rts.length - 1;
		log.debug("Using {} render threads", threads);
		client.setGpuFlags(DrawCallbacks.GPU
			| (config.removeVertexSnapping() ? DrawCallbacks.NO_VERTEX_SNAPPING : 0)
			| DrawCallbacks.ZBUF
			| DrawCallbacks.RENDER_THREADS(threads)
		);
	}

	private boolean gpuComparison()
	{
		return BuildInfo.DEVELOPER_TOOLS && config.gpuComparisonMode();
	}

	private boolean waterProfileDisabled(GraphicsModConfig.WaterProfileMode mode)
	{
		return BuildInfo.DEVELOPER_TOOLS && config.rendererProfile() && config.waterProfileMode() == mode;
	}

	private int configuredRenderThreads()
	{
		int requested = Ints.constrainToRange(config.numThreads(), 0, GraphicsModConfig.MAX_RENDER_THREADS);
		return Math.min(Runtime.getRuntime().availableProcessors() - 1, requested);
	}

	private void startupWorldLoad()
	{
		WorldView root = client.getTopLevelWorldView();
		Scene scene = root.getScene();
		Player player = client.getLocalPlayer();
		LocalPoint local = player == null ? null : RegionManager.toMainWorld(root, player.getLocalLocation());
		updateAreaPlayerPosition(scene, local, root.getPlane());
		if (!gpuComparison() && config.roofMode() != GraphicsModConfig.RoofMode.OFF)
		{
			refreshNativeRoofState(client.getGameState());
			enableProximityRoofMode(scene);
			refreshRooftopTraversal(root);
		}
		loadScene(root, scene);
		swapScene(scene);
		for (WorldEntity subEntity : root.worldEntities())
		{
			WorldView sub = subEntity.getWorldView();
			log.debug("WorldView loading: {}", sub.getId());
			Scene subScene = sub.getScene();
			loadScene(sub, subScene);
			swapScene(subScene);
		}
	}

	@Override
	protected void shutDown()
	{
		skyColorEditor.setEnabledInSidebar(false);
		if (BuildInfo.DEVELOPER_TOOLS)
		{
			overlayManager.remove(roofTraceOverlay);
			gapDiagnosticOverlay.clear();
			overlayManager.remove(gapDiagnosticOverlay);
			skyRegionMapOverlay.stop();
			overlayManager.remove(skyRegionMapOverlay);
			roofTraceOverlay.clear();
		}
		++rendererGeneration;
		clientThread.invoke(this::stopRenderer);
	}

	private void stopRenderer()
	{
		for (SceneUpload upload : sceneUploads.values())
		{
			upload.cancelled = true;
		}
		sceneUploads.clear();
		sceneReloadRequested = false;

		drawingRootScene = false;
		sceneFboValid = false;
		clearWaterZones();
		areaPlayerScene = null;
		areaPlayerPosition = null;
		skyColorEditor.sceneLoading();
		roofOpening.reset();
		resetRooftopTraversal();
		restoreRoofMode();
		boolean ownsDrawCallbacks = client.getDrawCallbacks() == this;
		if (ownsDrawCallbacks)
		{
			client.setGpuFlags(0);
			client.setDrawCallbacks(null);
			client.setUnlockedFps(false);
			client.setExpandedMapLoading(0);
		}

		if (lwjglInitted)
		{
			lwjglInitted = false;
			if (textureArrayId != -1)
			{
				textureManager.freeTextureArray(textureArrayId);
				textureArrayId = -1;
			}
			textureAnimations = null;

			root.free();
			for (SceneContext sub : subs)
			{
				if (sub != null)
				{
					sub.free();
				}
			}
			shutdownInterfaceTexture();
			shutdownProgram();
			shutdownVao();
			shutdownBuffers();
			shutdownFbo();
		}

		if (awtContext != null)
		{
			awtContext.destroy();
			awtContext = null;
			if (client.getDrawCallbacks() == null)
			{
				canvas.setIgnoreRepaint(false);
			}
		}

		if (debugCallback != null)
		{
			debugCallback.free();
			debugCallback = null;
		}

		glCapabilities = null;
		if (ownsDrawCallbacks)
		{
			client.resizeCanvas();
			// Rebuild the scene to remove any tile-flag overrides we applied.
			requestSceneReload();
		}
	}

	@Provides
	GraphicsModConfig provideConfig(ConfigManager configManager)
	{
		GraphicsModConfig graphicsConfig = configManager.getConfig(GraphicsModConfig.class);
		ConfigMigrations.importGpuSettings(configManager, graphicsConfig);
		return graphicsConfig;
	}

	@Subscribe(priority = 1)
	public void onProfileChanged(net.runelite.client.events.ProfileChanged event)
	{
		ConfigMigrations.importGpuSettings(configManager, config);
		skyColorEditor.climateProfileChanged();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged configChanged)
	{
		if (!configChanged.getGroup().equals(GraphicsModConfig.GROUP))
		{
			return;
		}
		if (BuildInfo.DEVELOPER_TOOLS && config.rendererProfile())
		{
			clientThread.invokeLater(rendererProfile::free);
		}
		if ("skyColorEditor".equals(configChanged.getKey()))
		{
			skyColorEditor.setEnabledInSidebar(config.skyColorEditor());
		}
		if ("customSkyboxColors".equals(configChanged.getKey())) clientThread.invoke(skyColorEditor::resetTransition);
		if ("skyCaveOverride".equals(configChanged.getKey())) skyColorEditor.refreshDefaults();
		clientThread.invokeLater(() ->
		{
			if (client.getDrawCallbacks() != this)
			{
				return;
			}
			switch (configChanged.getKey())
			{
				case "graphicsModGapDiagnostics":
					if (BuildInfo.DEVELOPER_TOOLS && config.gapDiagnostics()) gapDiagnosticOverlay.capture();
					else gapDiagnosticOverlay.clear();
					break;
				case "graphicsModShorelineDiagnostics":
					if ((BuildInfo.DEVELOPER_TOOLS && config.shorelineDiagnostics()))
					{
						WorldView view = client.getTopLevelWorldView();
						Player player = client.getLocalPlayer();
						if (view != null && view.getScene() != null && player != null && player.getLocalLocation() != null)
						{
							LocalPoint location = player.getLocalLocation();
							new ShorelineDistance().logNearby(view.getScene(), view.getPlane(), location.getSceneX(), location.getSceneY());
						}
						else
						{
							log.debug("Shoreline diagnostic unavailable: player or scene is not ready");
						}
					}
					break;
				case "gpuComparisonMode":
					rendererProfile.free();
					roofOpening.reset();
					roofTraceOverlay.clear();
					restoreRoofMode();
					resetRooftopTraversal();
					requestSceneReload();
					break;
				case "waterlineExcludedObjects":
					AoObjectType.setWaterlineExcluded(config.waterlineExcludedObjects());
					requestSceneReload();
					break;
				case "unlockFps":
				case "vsyncMode":
				case "fpsTarget":
					setupSyncMode();
					break;
				case "expandedMapLoadingChunks":
					client.setExpandedMapLoading(config.expandedMapLoadingZones());
					// Reload terrain after changing the map extent.
					requestSceneReload();
					break;
			case "hideUnrelatedMaps":
			case "graphicsModExperimentGapFiller":
				areaPlayerScene = null;
				requestSceneReload();
				break;
				case GraphicsModConfig.ROOF_MODE:
					roofOpening.reset();
					roofTraceOverlay.clear();
					if (config.roofMode() == GraphicsModConfig.RoofMode.OFF)
					{
						restoreRoofMode();
						resetRooftopTraversal();
					}
					// PreMapLoad prepares the new groups before geometry is uploaded.
					requestSceneReload();
					break;
				case "removeVertexSnapping":
					setupGpuFlags();
					break;
				case "uiScalingMode":
				case "colorBlindMode":
					shutdownProgram();
					initProgram();
					break;
				case "numThreads":
					for (RenderThread thread : rts)
					{
						thread.vaoO.free();
						thread.vaoA.free();
					}

					int numThreads = configuredRenderThreads();
					rts = new RenderThread[numThreads + 1];
					for (int i = 0; i < rts.length; ++i)
					{
						var rt = new RenderThread();
						rt.modelUploader = new ModelUploader();
						rt.vaoO = new VAOList(i > 0);
						rt.vaoA = new VAOList(i > 0);
						rts[i] = rt;
					}

					setupGpuFlags();
					break;
				default:
					break;
			}
		});
	}

	@Subscribe
	public void onPreMapLoad(PreMapLoad event)
	{
		if (!gpuComparison() && config.roofMode() != GraphicsModConfig.RoofMode.OFF && client.getDrawCallbacks() == this
			&& event.getScene().getWorldViewId() == WorldView.TOPLEVEL)
		{
			enableProximityRoofMode(event.getScene());
		}
	}

	private void enableProximityRoofMode(Scene scene)
	{
		prepareRoofMode(scene);
		if (roofFlagOverrides != null) roofFlagOverrides.apply(scene);

		scene.buildRoofs();
		roofOpening.invalidateRoofLinks(scene);
	}

	private synchronized void prepareRoofMode(Scene scene)
	{
		if (roofModeScene != scene)
		{
			restoreRoofMode();
			roofModeScene = scene;
			previousRoofMode = scene.getRoofRemovalMode();
		}
		// A nonzero mode uses RuneLite's roof groups instead of the client's
		// camera/position plane suppression. The selected group is rendered
		// with the local dither opening by Zone.
		applyRoofMode(scene, nativeRoofOverride > 0);
	}

	private void refreshNativeRoofState(GameState state)
	{
		// PreMapLoad runs on the map loader, so it can only use this snapshot.
		// The game uses its normal roof setting at zero and an explicit override for positive values.
		boolean inWorld = state == GameState.LOGGED_IN || state == GameState.LOADING;
		nativeRoofOverride = inWorld ? client.getVarbitValue(VarbitID.OPTION_HIDE_ROOFTOPS_OVERRIDE) : 0;
		int course = inWorld ? client.getVarbitValue(VarbitID.HELPER_AGILITY_CURRENT_COURSE) : 0;
		if (course != agilityCourse)
		{
			rooftopCourse = course > 0 && isRooftopCourseName(client.getEnum(AGILITY_COURSE_NAMES).getStringValue(course));
			agilityCourse = course;
		}
		if (inWorld && (BuildInfo.DEVELOPER_TOOLS && config.roofVisibilityDebug()))
		{
			nativeHideRoofs = client.getVarbitValue(VarbitID.OPTION_HIDE_ROOFTOPS);
		}
	}

	static boolean isRooftopCourseName(String name)
	{
		return name != null && name.endsWith(" Rooftops");
	}

	private void refreshRooftopTraversal(WorldView worldView)
	{
		Player player = client.getLocalPlayer();
		if (player == null) return;
		if (player.getWorldView().getId() != worldView.getId())
		{
			resetRooftopTraversal();
			return;
		}
		LocalPoint location = player.getLocalLocation();
		Scene scene = worldView.getScene();
		if (location == null || scene == null) return;

		int plane = worldView.getPlane();
		WorldPoint position = new WorldPoint(scene.getBaseX() + location.getSceneX(),
			scene.getBaseY() + location.getSceneY(), plane);
		boolean standingOnRoof = RoofOpening.isStandingOnRoof(scene.getRoofs(), plane, location.getSceneX(), location.getSceneY());
		long now = System.nanoTime();
		if (standingOnRoof)
		{
			lastRooftopPosition = position;
			lastRooftopNanos = now;
		}
		else if (!withinRooftopGap(lastRooftopPosition, position, now - lastRooftopNanos))
		{
			lastRooftopPosition = null;
		}
		rooftopTraversal = rooftopCourse || lastRooftopPosition != null;
	}

	static boolean withinRooftopGap(WorldPoint lastRoof, WorldPoint current, long elapsedNanos)
	{
		// Allow short gaps between roof tiles without extending the grace on every step.
		return lastRoof != null && current.getPlane() > 0 && elapsedNanos < ROOFTOP_GAP_GRACE_NANOS
			&& lastRoof.distanceTo2D(current) <= Constants.CHUNK_SIZE;
	}

	private void resetRooftopTraversal()
	{
		rooftopTraversal = false;
		lastRooftopPosition = null;
	}

	private void applyRoofMode(Scene scene, boolean nativeOverride)
	{
		appliedRoofMode = nativeOverride ? 0 : Constants.ROOF_FLAG_POSITION;
		scene.setRoofRemovalMode(appliedRoofMode);
	}

	private synchronized void syncRoofMode(Scene scene)
	{
		int desiredMode = nativeRoofOverride > 0 ? 0 : Constants.ROOF_FLAG_POSITION;
		if (scene != null && scene == roofModeScene
			&& (appliedRoofMode != desiredMode || scene.getRoofRemovalMode() != desiredMode))
		{
			applyRoofMode(scene, nativeRoofOverride > 0);
		}
	}

	private synchronized void restoreRoofMode()
	{
		if (roofModeScene != null)
		{
			if (roofModeScene.getRoofRemovalMode() == appliedRoofMode)
			{
				roofModeScene.setRoofRemovalMode(previousRoofMode);
			}
			roofModeScene = null;
		}
	}

	@Subscribe
	public void onPostMenuSort(PostMenuSort event)
	{
		interfaceHoverMouse = null;
		objectHoverScene = null;
		objectHoverRoofId = 0;
		if (client.getDrawCallbacks() != this || !(!gpuComparison() && config.roofMode().usesHover()) || rooftopTraversal
			|| client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		WorldView worldView = client.getTopLevelWorldView();
		if (worldView == null) return;
		Scene scene = worldView.getScene();
		if (scene == null) return;
		int[][][] roofs = scene.getRoofs();
		int plane = worldView.getPlane();
		MenuEntry[] entries = client.getMenu().getMenuEntries();
		for (int i = entries.length - 1; i >= 0; i--)
		{
			MenuEntry entry = entries[i];
			if (entry.getWorldViewId() != scene.getWorldViewId()) continue;
			int roofId = RoofOpening.objectHoverRoofId(roofs, plane, entry.getType(), entry.getParam0(), entry.getParam1());
			if (roofId <= 0 && RoofOpening.isObjectMenuAction(entry.getType()))
			{
				int x = entry.getParam0(), z = entry.getParam1();
				Tile[][][] tiles = scene.getTiles();
				if (tiles != null && plane >= 0 && plane < tiles.length && x >= 0 && x < tiles[plane].length
					&& z >= 0 && z < tiles[plane][x].length && tiles[plane][x][z] != null)
				{
					Tile tile = tiles[plane][x][z];
					if (tile.getWallObject() != null && tile.getWallObject().getId() == entry.getIdentifier())
					{
						roofId = RoofOpening.wallHoverRoofId(roofs, plane, x, z);
					}
					for (GameObject object : tile.getGameObjects())
					{
						if (roofId > 0) break;
						if (object == null || object.getId() != entry.getIdentifier()) continue;
						Point min = object.getSceneMinLocation(), max = object.getSceneMaxLocation();
						roofId = RoofOpening.objectFootprintRoofId(roofs, plane, min.getX(), min.getY(), max.getX(), max.getY());
						if (roofId > 0) break;
					}
				}
			}
			if (roofId <= 0) continue;
			objectHoverScene = scene;
			objectHoverMouse = client.getMouseCanvasPosition();
			objectHoverPlane = plane;
			objectHoverRoofId = roofId;
			return;
		}
	}

	private boolean isMouseOverInterface()
	{
		Point mouse = client.getMouseCanvasPosition();
		if (mouse == null) return false;
		if (mouse.equals(interfaceHoverMouse)) return interfaceHovered;
		interfaceHoverMouse = mouse;
		Widget chat = client.isResized() && client.getVarbitValue(VarbitID.CHATBOX_TRANSPARENCY) == 1
			? client.getWidget(InterfaceID.Chatbox.CHATDISPLAY) : null;
		boolean transparentChat = chat != null && !chat.isHidden() && chat.getBounds().contains(mouse.getX(), mouse.getY());
		interfaceHovered = containsInterface(client.getWidgetRoots(), mouse, transparentChat, chat);
		return interfaceHovered;
	}

	private boolean containsInterface(Widget[] widgets, Point mouse, boolean transparentChat, Widget chat)
	{
		if (widgets == null) return false;
		for (Widget widget : widgets)
		{
			if (widget == null || widget.isHidden() || !widget.getBounds().contains(mouse.getX(), mouse.getY())) continue;
			if (transparentChat && (widget == chat || widget.getId() == InterfaceID.Chatbox.SCROLLAREA
				|| widget.getId() == InterfaceID.Chatbox.CHAT_BACKGROUND)) continue;
			java.awt.Rectangle bounds = widget.getBounds();
			boolean coversViewport = bounds.width >= client.getViewportWidth() && bounds.height >= client.getViewportHeight();
			boolean chatContainer = transparentChat && (widget.getId() == InterfaceID.Chatbox.CHATAREA
				|| widget.getId() == InterfaceID.Chatbox.UNIVERSE || widget.getId() == InterfaceID.ToplevelOsrsStretch.CHAT_CONTAINER);
			if (!coversViewport && !chatContainer && (widget.getNoClickThrough() || widget.getType() != WidgetType.LAYER)) return true;
			if (containsInterface(widget.getChildren(), mouse, transparentChat, chat)
				|| containsInterface(widget.getStaticChildren(), mouse, transparentChat, chat)
				|| containsInterface(widget.getDynamicChildren(), mouse, transparentChat, chat)
				|| containsInterface(widget.getNestedChildren(), mouse, transparentChat, chat)) return true;
		}
		return false;
	}

	private void requestSceneReload()
	{
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			client.setGameState(GameState.LOADING);
		}
	}

	private void setupSyncMode()
	{
		final boolean unlockFps = config.unlockFps();
		client.setUnlockedFps(unlockFps);

		// Without unlocked fps, the client manages sync on its 20ms timer
		SyncMode syncMode = unlockFps
			? this.config.syncMode()
			: SyncMode.OFF;

		int swapInterval = 0;
		switch (syncMode)
		{
			case ON:
				swapInterval = 1;
				break;
			case OFF:
				swapInterval = 0;
				break;
			case ADAPTIVE:
				swapInterval = -1;
				break;
		}

		int actualSwapInterval = awtContext.setSwapInterval(swapInterval);
		if (actualSwapInterval != swapInterval)
		{
			log.info("unsupported swap interval {}, got {}", swapInterval, actualSwapInterval);
		}

		client.setUnlockedFpsTarget(actualSwapInterval == 0 ? config.fpsTarget() : 0);
		checkGLErrors();
	}

	private Template createTemplate()
	{
		Template template = new Template();
		template.add(key ->
		{
			switch (key)
			{
				case "texture_config":
					return "#define TEXTURE_COUNT " + TextureManager.TEXTURE_COUNT + "\n";
				case "water_materials":
					return "#define SWAMP_WATER_RGB " + TerrainBlender.SWAMP_WATER_RGB + "u\n";
				case "sampling_mode":
					return "#define SAMPLING_MODE " + config.uiScalingMode().ordinal() + "\n";
				case "colorblind_mode":
					return "#define COLORBLIND_MODE " + config.colorBlindMode().ordinal() + "\n";
			}
			return null;
		});
		template.addInclude(GraphicsModPlugin.class);
		template.addInclude(GpuPlugin.class);
		return template;
	}

	private void initProgram() throws ShaderException
	{
		// macOS core profile has no default VAO, so the shaders won't validate unless a VAO is bound
		glBindVertexArray(vaoUiHandle);

		Template template = createTemplate();
		glProgram = PROGRAM.compile(template, program ->
		{
			glUseProgram(program);
			glUniform1i(glGetUniformLocation(program, "textures"), 1);
			glUniform1i(glGetUniformLocation(program, "waterBackdropColor"), 2);
			glUniform1i(glGetUniformLocation(program, "waterBackdropSurface"), 3);
			glUniform1i(glGetUniformLocation(program, "shorelineSegments"), 4);
			glUseProgram(0);
		});
		glUiProgram = UI_PROGRAM.compile(template);
		glSkyProgram = SKY_PROGRAM.compile(template);
		uniSkyHorizon = glGetUniformLocation(glSkyProgram, "horizonColor");
		uniSkyGradient = glGetUniformLocation(glSkyProgram, "gradientStrength");
		uniSkyView = glGetUniformLocation(glSkyProgram, "view");
		try
		{
			glGapBackgroundProgram = GAP_BACKGROUND_PROGRAM.compile(template);
			uniGapBackgroundProjection = glGetUniformLocation(glGapBackgroundProgram, "worldProj");
			uniGapBackgroundBounds = glGetUniformLocation(glGapBackgroundProgram, "fogBounds");
			uniGapBackgroundBase = glGetUniformLocation(glGapBackgroundProgram, "base");
		}
		catch (ShaderException ex)
		{
			log.warn("Experimental gap filler shader could not start", ex);
		}
		sceneEffects.initPrograms(template);

		glBindVertexArray(0);

		initUniforms();
		if (textureAnimations != null) uploadTextureAnimations();
	}

	private void uploadTextureAnimations()
	{
		glUseProgram(glProgram);
		glUniform2fv(uniTextureAnimations, textureAnimations);
		glUseProgram(0);
	}

	private void initUniforms()
	{
		uniWorldProj = glGetUniformLocation(glProgram, "worldProj");
		uniEntityProj = glGetUniformLocation(glProgram, "entityProj");
		uniEntityTint = glGetUniformLocation(glProgram, "entityTint");
		uniSmoothBanding = glGetUniformLocation(glProgram, "smoothBanding");
		uniBrightness = glGetUniformLocation(glProgram, "brightness");
		uniTerrainShadowLift = glGetUniformLocation(glProgram, "terrainShadowLift");
		uniLandSmoothing = glGetUniformLocation(glProgram, "landSmoothing");
		uniLavaEnabled = glGetUniformLocation(glProgram, "lavaEnabled");
		uniLavaTime = glGetUniformLocation(glProgram, "lavaTime");
		uniLavaSize = glGetUniformLocation(glProgram, "lavaSize");
		uniLavaMinSize = glGetUniformLocation(glProgram, "lavaMinSize");
		uniLavaBandSpread = glGetUniformLocation(glProgram, "lavaBandSpread");
		uniLavaEdgeStyle = glGetUniformLocation(glProgram, "lavaEdgeStyle");
		uniLavaEdgeSolidWorld = glGetUniformLocation(glProgram, "lavaEdgeSolidWorld");
		uniLavaEdgeCrustColor = glGetUniformLocation(glProgram, "lavaEdgeCrustColor");
		uniLavaEdgeColor = glGetUniformLocation(glProgram, "lavaEdgeColor");
		uniLavaBrightness = glGetUniformLocation(glProgram, "lavaBrightness");
		uniLavaDarkSpotFrequency = glGetUniformLocation(glProgram, "lavaDarkSpotFrequency");
		uniLavaBubbleCoverage = glGetUniformLocation(glProgram, "lavaBubbleCoverage");
		uniLavaTerrainShading = glGetUniformLocation(glProgram, "lavaTerrainShading");
		uniWaterSmoothing = glGetUniformLocation(glProgram, "waterSmoothing");
		uniWaterPass = glGetUniformLocation(glProgram, "waterPass");
		uniWaterCopyBounds = glGetUniformLocation(glProgram, "waterCopyBounds");
		uniWaterCopyCount = glGetUniformLocation(glProgram, "waterCopyCount");
		uniWaterOpacity = glGetUniformLocation(glProgram, "waterOpacity");
		uniWaterOpaqueDepth = glGetUniformLocation(glProgram, "waterOpaqueDepth");
		uniWaterWhiteShoreline = glGetUniformLocation(glProgram, "waterWhiteShoreline");
		uniWaterlineTypes = glGetUniformLocation(glProgram, "waterlineTypes");
		uniShorelineStyle = glGetUniformLocation(glProgram, "shorelineStyle");
		uniShorelineHasSegments = glGetUniformLocation(glProgram, "shorelineHasSegments");
		uniShorelineViewport = glGetUniformLocation(glProgram, "shorelineViewport");
		uniWaterView = glGetUniformLocation(glProgram, "waterView");
		uniWaterViewHorizontal = glGetUniformLocation(glProgram, "waterViewHorizontal");
		uniWaterHighlightIntensity = glGetUniformLocation(glProgram, "waterHighlightIntensity");
		uniWaterRippleStyle = glGetUniformLocation(glProgram, "waterRippleStyle");
		uniWaterRippleSize = glGetUniformLocation(glProgram, "waterRippleSize");
		uniWaterRippleBandLayers = glGetUniformLocation(glProgram, "waterRippleBandLayers");
		uniWaterRippleSides = glGetUniformLocation(glProgram, "waterRippleSides");
		uniWaterRippleMerge = glGetUniformLocation(glProgram, "waterRippleMerge");
		uniWaterRippleHighlightSize = glGetUniformLocation(glProgram, "waterRippleHighlightSize");
		uniWaterOrigin = glGetUniformLocation(glProgram, "waterOrigin");
		uniWaterBackdropDebug = glGetUniformLocation(glProgram, "waterBackdropDebug");
		uniWaterProfileTransmission = glGetUniformLocation(glProgram, "waterProfileTransmission");
		uniShallowsStyle = glGetUniformLocation(glProgram, "shallowsStyle");
		uniShallowsBands = glGetUniformLocation(glProgram, "shallowsBands");
		uniWaterBrightness = glGetUniformLocation(glProgram, "waterBrightness");
		uniWaterTerrainShading = glGetUniformLocation(glProgram, "waterTerrainShading");
		uniWaterDepthDecode = glGetUniformLocation(glProgram, "waterDepthDecode");
		uniWaterAnimationTime = glGetUniformLocation(glProgram, "waterAnimationTime");
		uniUseFog = glGetUniformLocation(glProgram, "useFog");
		uniFogColor = glGetUniformLocation(glProgram, "fogColor");
		uniFogDepth = glGetUniformLocation(glProgram, "fogDepth");
		uniFogOpacity = glGetUniformLocation(glProgram, "fogOpacity");
		uniSkyFadeDepth = glGetUniformLocation(glProgram, "skyFadeDepth");
		uniSkyColor = glGetUniformLocation(glProgram, "skyColor");
		uniFogBounds = glGetUniformLocation(glProgram, "fogBounds");
		uniTextureLightMode = glGetUniformLocation(glProgram, "textureLightMode");
		uniTick = glGetUniformLocation(glProgram, "tick");
		uniBlockMain = glGetUniformBlockIndex(glProgram, "uniforms");
		uniTextures = glGetUniformLocation(glProgram, "textures");
		uniTextureAnimations = glGetUniformLocation(glProgram, "textureAnimations");
		uniBase = glGetUniformLocation(glProgram, "base");
		uniDitherRoof = glGetUniformLocation(glProgram, "ditherRoof");
		uniRoofOpening = glGetUniformLocation(glProgram, "roofOpening");
		uniRoofDitherSize = glGetUniformLocation(glProgram, "roofDitherSize");
		uniColorblindIntensity = glGetUniformLocation(glProgram, "colorblindIntensity");

		uniTex = glGetUniformLocation(glUiProgram, "tex");
		uniTexTargetDimensions = glGetUniformLocation(glUiProgram, "targetDimensions");
		uniTexSourceDimensions = glGetUniformLocation(glUiProgram, "sourceDimensions");
		uniUiAlphaOverlay = glGetUniformLocation(glUiProgram, "alphaOverlay");
		uniUiColorblindIntensity = glGetUniformLocation(glUiProgram, "colorblindIntensity");
	}

	private void shutdownProgram()
	{
		glDeleteProgram(glProgram);
		glProgram = 0;

		glDeleteProgram(glSkyProgram);
		glSkyProgram = 0;
		glDeleteProgram(glGapBackgroundProgram);
		glGapBackgroundProgram = 0;

		glDeleteProgram(glUiProgram);
		glUiProgram = 0;
		sceneEffects.deletePrograms();
	}

	private void initVao()
	{
		// Create UI VAO
		vaoUiHandle = glGenVertexArrays();
		// Create UI buffer
		vboUiHandle = glGenBuffers();
		glBindVertexArray(vaoUiHandle);

		FloatBuffer vboUiBuf = BufferUtils.createFloatBuffer(5 * 4);
		vboUiBuf.put(new float[]{
			// positions     // texture coords
			1f, 1f, 0f, 1f, 0f, // top right
			1f, -1f, 0f, 1f, 1f, // bottom right
			-1f, -1f, 0f, 0f, 1f, // bottom left
			-1f, 1f, 0f, 0f, 0f  // top left
		});
		vboUiBuf.rewind();
		glBindBuffer(GL_ARRAY_BUFFER, vboUiHandle);
		glBufferData(GL_ARRAY_BUFFER, vboUiBuf, GL_STATIC_DRAW);

		// position attribute
		glVertexAttribPointer(0, 3, GL_FLOAT, false, 5 * Float.BYTES, 0);
		glEnableVertexAttribArray(0);

		// texture coord attribute
		glVertexAttribPointer(1, 2, GL_FLOAT, false, 5 * Float.BYTES, 3 * Float.BYTES);
		glEnableVertexAttribArray(1);

		// unbind VAO/VBO
		glBindVertexArray(0);
		glBindBuffer(GL_ARRAY_BUFFER, 0);
	}

	private void shutdownVao()
	{
		glDeleteBuffers(vboUiHandle);
		vboUiHandle = 0;

		glDeleteVertexArrays(vaoUiHandle);
		vaoUiHandle = 0;
	}

	private void initBuffers()
	{
		uniformBuffer = BufferUtils.createFloatBuffer(UNIFORM_BUFFER_SIZE);
		initGlBuffer(glUniformBuffer);
		Zone.initBuffer();

		for (int i = 0; i < rts.length; ++i)
		{
			rts[i].vaoO = new VAOList(i > 0);
			rts[i].vaoA = new VAOList(i > 0);
		}
	}

	private void initGlBuffer(GLBuffer glBuffer)
	{
		glBuffer.glBufferId = glGenBuffers();
	}

	private void shutdownBuffers()
	{
		destroyGlBuffer(glUniformBuffer);
		uniformBuffer = null;
		Zone.freeBuffer();

		for (int i = 0; i < rts.length; ++i) // NOPMD: ForLoopCanBeForeach
		{
			if (rts[i].vaoO != null)
			{
				rts[i].vaoO.free();
				rts[i].vaoO = null;
			}
			if (rts[i].vaoA != null)
			{
				rts[i].vaoA.free();
				rts[i].vaoA = null;
			}
		}
	}

	private void destroyGlBuffer(GLBuffer glBuffer)
	{
		if (glBuffer.glBufferId != -1)
		{
			glDeleteBuffers(glBuffer.glBufferId);
			glBuffer.glBufferId = -1;
		}
		glBuffer.size = -1;
	}

	private void initInterfaceTexture()
	{
		interfacePbo = glGenBuffers();

		interfaceTexture = glGenTextures();
		glBindTexture(GL_TEXTURE_2D, interfaceTexture);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
		glBindTexture(GL_TEXTURE_2D, 0);
	}

	private void shutdownInterfaceTexture()
	{
		glDeleteBuffers(interfacePbo);
		glDeleteTextures(interfaceTexture);
		interfaceTexture = -1;
	}

	private void initFbo(int width, int height, int aaSamples, boolean withSurface)
	{
		sceneSamples = aaSamples;
		if (aaSamples > 0)
		{
			glEnable(GL_MULTISAMPLE);
		}
		else
		{
			glDisable(GL_MULTISAMPLE);
		}

		// Create and bind the FBO
		fboScene = glGenFramebuffers();
		glBindFramebuffer(GL_FRAMEBUFFER, fboScene);

		// Color render buffer
		rboColorBuffer = glGenRenderbuffers();
		glBindRenderbuffer(GL_RENDERBUFFER, rboColorBuffer);
		glRenderbufferStorageMultisample(GL_RENDERBUFFER, aaSamples, GL_RGBA, width, height);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, rboColorBuffer);

		// Depth render buffer
		rboDepthBuffer = glGenRenderbuffers();
		glBindRenderbuffer(GL_RENDERBUFFER, rboDepthBuffer);
		glRenderbufferStorageMultisample(GL_RENDERBUFFER, aaSamples, GL_DEPTH_COMPONENT32F, width, height);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, rboDepthBuffer);
		if (withSurface)
		{
			if (aaSamples == 0)
			{
				sceneSurfaceTexture = SceneEffects.createTexture(width, height, GL_R32UI, GL_RED_INTEGER, GL_UNSIGNED_INT);
				glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, sceneSurfaceTexture, 0);
			}
			else
			{
				rboSceneSurface = glGenRenderbuffers();
				glBindRenderbuffer(GL_RENDERBUFFER, rboSceneSurface);
				glRenderbufferStorageMultisample(GL_RENDERBUFFER, aaSamples, GL_R32UI, width, height);
				glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_RENDERBUFFER, rboSceneSurface);
			}
			glDrawBuffers(SCENE_WITH_SURFACE);
		}

		int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		if (status != GL_FRAMEBUFFER_COMPLETE)
		{
			if (withSurface)
			{
				log.warn("Scene effects framebuffer is incomplete: {}", status);
				shutdownFbo();
				initFbo(width, height, aaSamples, false);
				return;
			}
			throw new RuntimeException("FBO is incomplete. status: " + status);
		}

		// Reset
		glBindFramebuffer(GL_FRAMEBUFFER, awtContext.getFramebuffer(false));
		glBindRenderbuffer(GL_RENDERBUFFER, 0);
	}

	private boolean hasSceneSurface()
	{
		return rboSceneSurface != 0 || sceneSurfaceTexture != 0;
	}

	private void shutdownFbo()
	{
		rendererProfile.free();
		sceneEffects.deleteBuffers();
		waterBackdrop.free();
		glDeleteTextures(sceneSurfaceTexture);
		sceneSurfaceTexture = 0;
		if (rboSceneSurface != 0)
		{
			glDeleteRenderbuffers(rboSceneSurface);
			rboSceneSurface = 0;
		}
		if (fboScene != -1)
		{
			glDeleteFramebuffers(fboScene);
			fboScene = -1;
		}

		if (rboColorBuffer != 0)
		{
			glDeleteRenderbuffers(rboColorBuffer);
			rboColorBuffer = 0;
		}

		if (rboDepthBuffer != 0)
		{
			glDeleteRenderbuffers(rboDepthBuffer);
			rboDepthBuffer = 0;
		}
	}

	@Override
	public void preSceneDraw(Scene scene, Projection entityProjection,
		float cameraX, float cameraY, float cameraZ, float cameraPitch, float cameraYaw,
		int minLevel, int level, int maxLevel, Set<Integer> hideRoofIds)
	{
		boolean topLevel = scene.getWorldViewId() == WorldView.TOPLEVEL;
		SceneContext ctx = topLevel ? context(scene) : drawContext(scene);
		if (topLevel) drawingRootScene = ctx != null;
		if (ctx == null)
		{
			if (topLevel) sceneFboValid = false;
			return;
		}

		ctx.cameraX = (int) cameraX;
		ctx.cameraY = (int) cameraY;
		ctx.cameraZ = (int) cameraZ;
		ctx.minLevel = minLevel;
		ctx.level = level;
		boolean customRoofMode = topLevel && !gpuComparison() && config.roofMode() != GraphicsModConfig.RoofMode.OFF;
		boolean suspendReveals = customRoofMode && nativeRoofOverride > 0;
		boolean cameraOnly = customRoofMode && rooftopTraversal;
		boolean useClientVisibility = !customRoofMode || suspendReveals;
		ctx.maxLevel = useClientVisibility ? maxLevel : Constants.MAX_Z - 1;
		ctx.hideRoofIds = useClientVisibility ? hideRoofIds : java.util.Collections.emptySet();

		if (topLevel)
		{
			if (BuildInfo.DEVELOPER_TOOLS && config.rendererProfile() && log.isDebugEnabled() && rendererProfile.isNewBatch())
			{
				log.debug("Renderer profile settings comparison={} water={} opacity={} waves={} shallows={} waterline={} objects={} actors={} lava={} ao={} rim={} roofs={} smoothing={} waterVariant={}",
					gpuComparison(), config.stylizedWater(), config.waterOpacity(), config.waterWaves(),
					config.waterShorelineShallows(), config.waterWhiteShoreline(), config.waterObjectWaterlines(),
					config.waterActorWaterlines(), config.enableLava(), config.ambientOcclusionEnabled(),
					config.rimLightingEnabled(), config.roofMode(), config.terrainSmoothing(), config.waterProfileMode());
			}
			rendererProfile.begin(BuildInfo.DEVELOPER_TOOLS && config.rendererProfile() && log.isDebugEnabled(), gpuComparison());
			traceWindmill = BuildInfo.DEVELOPER_TOOLS && config.roofVisibilityDebug() && log.isDebugEnabled();
			windmillDraw = null;
			if (customRoofMode)
			{
				syncRoofMode(scene);
			}
			for (int i = 0; i < rts.length; ++i) // NOPMD: ForLoopCanBeForeach
			{
				rts[i].vaoO.map();
				rts[i].vaoA.map();
			}

			this.cameraYaw = client.getCameraYaw();
			this.cameraPitch = client.getCameraPitch();
			preSceneDrawToplevel(scene, cameraX, cameraY, cameraZ, cameraPitch, cameraYaw);
			long roofStarted = rendererProfile.beginCpu();
			updateRoofRendering(scene, ctx, cameraX, cameraY, cameraZ, maxLevel, hideRoofIds, customRoofMode, suspendReveals, cameraOnly);
			rendererProfile.endRoof(roofStarted);
			rendererProfile.beginStage(5);
			if (!useClientVisibility && !hideRoofIds.isEmpty())
			{
				// RuneLite 1.13.8 passes its live set here and reads it again before
				// drawDynamic. Let our roof groups decide visibility for both paths.
				hideRoofIds.clear();
			}
		}
		else
		{
			System.arraycopy(((FloatProjection) entityProjection).getProjection(), 0, ctx.projection, 0, 16);
			if (drawStylizedWater) waterBackdrop.transformProjection(ctx.projection, ctx.waterProjection);
			glUniformMatrix4fv(uniEntityProj, false, ctx.projection);
			glUniform4i(uniEntityTint, scene.getOverrideHue(), scene.getOverrideSaturation(), scene.getOverrideLuminance(), scene.getOverrideAmount());
		}
	}

	private void updateRoofRendering(Scene scene, SceneContext ctx, float cameraX, float cameraY, float cameraZ,
		int maxLevel, Set<Integer> hideRoofIds, boolean customRoofMode, boolean suspendReveals, boolean cameraOnly)
	{
		glUniform1i(uniDitherRoof, 0);
		if (!customRoofMode)
		{
			return;
		}
		int level = ctx.level;
		boolean fadeRoofs = !suspendReveals && !cameraOnly;
		GraphicsModConfig.RoofMode mode = config.roofMode();
		boolean proximity = mode.usesProximity();
		GameState state = client.getGameState();
		Player player = state == GameState.LOGGED_IN ? client.getLocalPlayer() : null;
		glUniform1i(uniRoofDitherSize, Ints.constrainToRange(config.roofDitherSize(), 1, 6));
		if (!suspendReveals && (state == GameState.LOADING || state == GameState.LOGGED_IN && player == null))
		{
			roofOpening.holdDuringLoad(scene, System.nanoTime(), cameraOnly);
			return;
		}
		boolean revealOnHover = fadeRoofs && mode.usesHover()
			&& (!config.roofBlockInterfaceHover() || !isMouseOverInterface());
		LocalPoint playerPoint = player != null ? player.getLocalLocation() : null;
		float[] hoverDirection = revealOnHover && playerPoint != null ? RoofOpening.mouseDirection(client) : null;
		LocalPoint hoveredPoint = hoverDirection != null
			? RoofOpening.mouseGround(client, level, playerPoint, hoverDirection) : null;
		float hoveredHeight = hoveredPoint != null ? Perspective.getTileHeight(client, hoveredPoint, level) : 0f;
		int hoveredObjectRoof = revealOnHover && player != null && objectHoverScene == scene
			&& objectHoverPlane == level && objectHoverMouse != null && !client.isMenuOpen()
			&& objectHoverMouse.equals(client.getMouseCanvasPosition()) ? objectHoverRoofId : 0;
		Set<Integer> hoveredRoofs = java.util.Collections.emptySet();
		float[] hoverRayTarget = null;
		if (hoverDirection != null && !client.isMenuOpen())
		{
			hoverRayTarget = hoveredPoint != null
				? new float[]{hoveredPoint.getX(), hoveredHeight, hoveredPoint.getY()}
				: RoofOpening.mouseRoofRay(client, playerPoint, getDrawDistance(), hoverDirection);
			hoveredRoofs = ctx.roofIndex().trace(0, client.getCameraFpX(), client.getCameraFpZ(), client.getCameraFpY(),
				hoverRayTarget[0], hoverRayTarget[1], hoverRayTarget[2], true);
		}
		boolean revealDestination = fadeRoofs && player != null && config.revealDestination();
		boolean revealOccluders = !suspendReveals && playerPoint != null;
		float playerGround = revealOccluders
			? Perspective.getTileHeight(client, playerPoint, player.getWorldView().getPlane()) : 0f;
		float playerHeight = playerGround - ROOF_CAMERA_TARGET_HEIGHT;
		int cameraRadius = ROOF_CAMERA_PROBE_RADIUS;
		if (BuildInfo.DEVELOPER_TOOLS)
		{
			roofTraceOverlay.update(revealOccluders, cameraX, cameraY, cameraZ,
				playerPoint, playerHeight, hoveredPoint, hoveredHeight, hoverRayTarget, cameraRadius);
		}
		int proximityDistance = proximity
			? Ints.constrainToRange(config.roofProximityDistanceTiles(), 1, GraphicsModConfig.MAX_ROOF_PROXIMITY_DISTANCE) : 0;
		roofOpening.update(scene, level, player, suspendReveals, cameraOnly, proximityDistance,
			hoveredPoint, hoveredObjectRoof, hoveredRoofs, revealDestination ? client::getLocalDestinationLocation : null,
			Ints.constrainToRange(config.roofReturnDelay(), 0, 10000),
			Ints.constrainToRange(config.roofReturnDelay(), 0, 10000),
			revealOccluders ? ctx.roofIndex() : null, cameraRadius, cameraX, cameraZ, cameraY, playerHeight,
			Ints.constrainToRange(config.roofHoverDelay(), 0, 5000),
			config.roofSynchronizedReturn(),
			Ints.constrainToRange(config.wholeRoofFadeTime(), 50, 5000), config.roofEasing());
		if ((BuildInfo.DEVELOPER_TOOLS && config.roofVisibilityDebug()) && playerPoint != null && log.isDebugEnabled())
		{
			logRoofTransitions(scene, level, playerPoint);
			logRoofVisibility(scene, ctx, playerPoint, player.getWorldView().getPlane(), maxLevel, hideRoofIds, hoveredPoint, hoveredObjectRoof);
		}
		else
		{
			lastRoofDebugSnapshot = null;
			lastRoofTransitions = Map.of();
			lastRoofDebugDestination = null;
		}
	}

	private void logRoofTransitions(Scene scene, int plane, LocalPoint player)
	{
		LocalPoint destination = roofOpening.sampledDestination();
		Map<Integer, String> current = new HashMap<>();
		Map<Integer, String> changes = new TreeMap<>();
		roofOpening.byRoof.forEach((id, opening) ->
		{
			String owner = opening.cameraReveal ? "CAMERA" : opening.owner.name();
			String phase = opening.hoverDestinationHandoff ? "waiting-for-movement"
				: opening.handoffUntilMovement ? "destination-release"
				: opening.handoffDeadline != 0 ? "handoff" : opening.returning ? "returning"
				: opening.isFullyHidden() ? "hidden"
				: opening.fullyRevealed ? "waiting" : "opening";
			String state = owner + "/" + phase;
			current.put(id, state);
			String previous = lastRoofTransitions.getOrDefault(id, "visible");
			if (!state.equals(previous))
			{
				changes.put(id, previous + " -> " + state + " coverage=" + opening.coverage);
			}
		});
		lastRoofTransitions.forEach((id, previous) ->
		{
			if (!current.containsKey(id)) changes.put(id, previous + " -> visible coverage=0");
		});
		if (!changes.isEmpty() || !Objects.equals(destination, lastRoofDebugDestination))
		{
			String destinationTile = destination == null ? "none"
				: (scene.getBaseX() + destination.getSceneX()) + "," + (scene.getBaseY() + destination.getSceneY());
			log.debug("Roof transition player={},{},{} destination={} changes={}",
				scene.getBaseX() + player.getSceneX(), scene.getBaseY() + player.getSceneY(), plane, destinationTile, changes);
		}
		lastRoofTransitions = current;
		lastRoofDebugDestination = destination;
	}

	private void logRoofVisibility(Scene scene, SceneContext ctx, LocalPoint player, int playerPlane, int nativeMaxLevel,
		Set<Integer> nativeHidden, LocalPoint hovered, int objectRoof)
	{
		long now = System.nanoTime();
		if (lastRoofDebugSnapshot != null && now - nextRoofDebugSample < 0) return;
		nextRoofDebugSample = now + 250_000_000L;

		int worldX = scene.getBaseX() + player.getSceneX();
		int worldZ = scene.getBaseY() + player.getSceneY();
		int[][][] roofs = scene.getRoofs();
		String hoverTile = hovered == null ? "none" : (scene.getBaseX() + hovered.getSceneX()) + "," + (scene.getBaseY() + hovered.getSceneY());
		String snapshot = "player=" + worldX + "," + worldZ + "," + playerPlane + " renderPlane=" + ctx.level
			+ " mode=" + config.roofMode() + " sceneMode=" + scene.getRoofRemovalMode()
			+ " gameHideRoofs=" + nativeHideRoofs + " gameOverride=" + nativeRoofOverride + " agilityCourse=" + agilityCourse
			+ " rooftopCourse=" + rooftopCourse + " rooftopTraversal=" + rooftopTraversal
			+ " gameMinMax=" + ctx.minLevel + "," + nativeMaxLevel + " renderMax=" + ctx.maxLevel
			+ " gameHidden=" + nativeHidden + " renderHidden=" + ctx.hideRoofIds
			+ " standingOnRoof=" + RoofOpening.isStandingOnRoof(roofs, playerPlane, player.getSceneX(), player.getSceneY())
			+ " revealsSuspended=" + roofOpening.isSuspended()
			+ " playerRoofs=" + RoofOpening.describeRoofColumn(roofs, player)
			+ " rayTile=" + hoverTile + " rayRoofs=" + RoofOpening.describeRoofColumn(roofs, hovered)
			+ " objectRoof=" + objectRoof + " reveals=" + roofOpening.describeReveals();
		if (!snapshot.equals(lastRoofDebugSnapshot))
		{
			log.debug("Roof visibility {}", snapshot);
			lastRoofDebugSnapshot = snapshot;
		}
	}

	private void preSceneDrawToplevel(Scene scene,
		float cameraX, float cameraY, float cameraZ, float cameraPitch, float cameraYaw)
	{
		scene.setDrawDistance(getDrawDistance());

		// UBO
		uniformBuffer.clear();
		uniformBuffer
			.put(cameraYaw)
			.put(cameraPitch)
			.put(cameraX)
			.put(cameraY)
			.put(cameraZ);
		uniformBuffer.flip();

		glBindBuffer(GL_UNIFORM_BUFFER, glUniformBuffer.glBufferId);
		glBufferData(GL_UNIFORM_BUFFER, uniformBuffer, GL_DYNAMIC_DRAW);
		glBindBuffer(GL_UNIFORM_BUFFER, 0);
		uniformBuffer.clear();

		glBindBufferBase(GL_UNIFORM_BUFFER, 0, glUniformBuffer.glBufferId);

		checkGLErrors();

		final int canvasHeight = client.getCanvasHeight();
		final int canvasWidth = client.getCanvasWidth();

		final int viewportHeight = client.getViewportHeight();
		final int viewportWidth = client.getViewportWidth();
		final AffineTransform dpi = clientUI.getGraphicsConfiguration().getDefaultTransform();

		// Setup FBO and anti-aliasing
		{
			final AntiAliasingMode antiAliasingMode = config.antiAliasingMode();
			final Dimension stretchedDimensions = client.getStretchedDimensions();

			final int width = getScaledValue(dpi.getScaleX(), client.isStretchedEnabled() ? stretchedDimensions.width : canvasWidth);
			final int height = getScaledValue(dpi.getScaleY(), client.isStretchedEnabled() ? stretchedDimensions.height : canvasHeight);
			final boolean withSurface = (!gpuComparison() && config.stylizedWater())
				|| (sceneEffects.isAoAvailable() && (!gpuComparison() && config.ambientOcclusionEnabled())
					&& config.ambientOcclusionStrength() > 0 && ambientOcclusionSources() != 0)
				|| (sceneEffects.isRimAvailable() && ((!gpuComparison() && config.rimLightingEnabled()) || (!gpuComparison() && config.rimActors())));

			// Re-create fbo
			if (sceneWidth != width
				|| sceneHeight != height
				|| lastAntiAliasingMode != antiAliasingMode || withSurface != lastSurfaceRequested)
			{
				sceneFboValid = false;
				shutdownFbo();

				// Bind default FBO to check whether anti-aliasing is forced
				glBindFramebuffer(GL_FRAMEBUFFER, awtContext.getFramebuffer(false));
				final int forcedAASamples = glGetInteger(GL_SAMPLES);
				final int maxSamples = glGetInteger(GL_MAX_SAMPLES);
				final int maxSurfaceSamples = withSurface ? glGetInteger(GL_MAX_INTEGER_SAMPLES) : maxSamples;
				final int samples = forcedAASamples != 0 ? forcedAASamples
					: Math.min(antiAliasingMode.getSamples(), Math.min(maxSamples, maxSurfaceSamples));
				// A multisampled default framebuffer requires a matching sample count when blitting.
				final boolean attachSurface = withSurface && samples <= maxSurfaceSamples;
				if (withSurface && !attachSurface)
				{
					log.warn("Forced AA uses {} samples, but scene effects support at most {}", samples, maxSurfaceSamples);
				}

				log.debug("AA samples: {}, max samples: {}, forced samples: {}", samples, maxSamples, forcedAASamples);

				initFbo(width, height, samples, attachSurface);

				sceneWidth = width;
				sceneHeight = height;
				lastAntiAliasingMode = antiAliasingMode;
				lastSurfaceRequested = withSurface;
			}

			clearWaterZones();
			gapBackgroundZoneCount = 0;
			waterBackdrop.beginFrame();
			drawStylizedWater = hasSceneSurface() && (!gpuComparison() && config.stylizedWater())
				&& waterBackdrop.prepare(sceneWidth, sceneHeight, sceneSamples, awtContext.getFramebuffer(false),
					rboColorBuffer, rboSceneSurface, sceneSurfaceTexture);
			glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fboScene);
		}

		// Setup anisotropic filtering
		final int anisotropicFilteringLevel = config.anisotropicFilteringLevel();

		if (textureArrayId != -1 && lastAnisotropicFilteringLevel != anisotropicFilteringLevel)
		{
			textureManager.setAnisotropicFilteringLevel(textureArrayId, anisotropicFilteringLevel);
			lastAnisotropicFilteringLevel = anisotropicFilteringLevel;
		}

		// Setup viewport
		int renderWidthOff = client.getViewportXOffset();
		int renderHeightOff = client.getViewportYOffset();
		int renderCanvasHeight = canvasHeight;
		int renderViewportHeight = viewportHeight;
		int renderViewportWidth = viewportWidth;
		if (client.isStretchedEnabled())
		{
			Dimension dim = client.getStretchedDimensions();
			renderCanvasHeight = dim.height;

			double scaleFactorY = dim.getHeight() / canvasHeight;
			double scaleFactorX = dim.getWidth() / canvasWidth;

			// Pad the viewport a little because having ints for our viewport dimensions can introduce off-by-one errors.
			final int padding = 1;

			// Ceil the sizes because even if the size is 599.1 we want to treat it as size 600 (i.e. render to the x=599 pixel).
			renderViewportHeight = (int) Math.ceil(scaleFactorY * (renderViewportHeight)) + padding * 2;
			renderViewportWidth = (int) Math.ceil(scaleFactorX * (renderViewportWidth)) + padding * 2;

			// Floor the offsets because even if the offset is 4.9, we want to render to the x=4 pixel anyway.
			renderHeightOff = (int) Math.floor(scaleFactorY * (renderHeightOff)) - padding;
			renderWidthOff = (int) Math.floor(scaleFactorX * (renderWidthOff)) - padding;
		}

		final int viewportX = getScaledValue(dpi.getScaleX(), renderWidthOff);
		final int viewportY = getScaledValue(dpi.getScaleY(), renderCanvasHeight - renderViewportHeight - renderHeightOff);
		final int viewportPixelWidth = getScaledValue(dpi.getScaleX(), renderViewportWidth);
		final int viewportPixelHeight = getScaledValue(dpi.getScaleY(), renderViewportHeight);
		glViewport(viewportX, viewportY, viewportPixelWidth, viewportPixelHeight);

		glUseProgram(glProgram);

		// Setup uniforms
		final int drawDistance = getDrawDistance();
		final int fogDepth = config.fogDepth();
		int defaultSky = gpuComparison() ? client.getSkyboxColor() : skyColorEditor.defaultSky(client.getSkyboxColor(), config);
		final int sky = !gpuComparison() && (config.customSkyboxColors() || skyColorEditor.isPreviewing())
			? skyColorEditor.color(defaultSky) : defaultSky;
		glUniform1i(uniUseFog, fogDepth > 0 ? 1 : 0);
		float fogRed = (sky >> 16 & 0xFF) / 255f;
		float fogGreen = (sky >> 8 & 0xFF) / 255f;
		float fogBlue = (sky & 0xFF) / 255f;
		glUniform4f(uniFogColor, fogRed, fogGreen, fogBlue, 1f);
		glUniform1i(uniFogDepth, fogDepth);
		float fogOpacity = gpuComparison() ? 1f : Ints.constrainToRange(config.fogOpacity(), 0, 100) / 100f;
		float skyFadeDepth = fogDepth > 0 && !gpuComparison() ? Ints.constrainToRange(config.skyFadeDepth(), 0, 16) * (float) Perspective.LOCAL_TILE_SIZE : 0f;
		glUniform1f(uniFogOpacity, fogOpacity);
		glUniform1f(uniSkyFadeDepth, skyFadeDepth);
		sceneEffects.setFog(fogDepth > 0 ? fogDepth * (float) Perspective.LOCAL_TILE_SIZE : 0f,
			fogOpacity, skyFadeDepth, fogRed, fogGreen, fogBlue, sky);
		glUniform3f(uniSkyColor, (sky >> 16 & 0xFF) / 255f, (sky >> 8 & 0xFF) / 255f, (sky & 0xFF) / 255f);
		int expandedTiles = client.getExpandedMapLoading() * 8;
		float sceneMin = (1 - expandedTiles) * Perspective.LOCAL_TILE_SIZE;
		float sceneMax = (103 + expandedTiles) * Perspective.LOCAL_TILE_SIZE;
		float fogRadius = drawDistance * Perspective.LOCAL_TILE_SIZE;
		float minX = Math.max(sceneMin, cameraX - fogRadius);
		float minZ = Math.max(sceneMin, cameraZ - fogRadius);
		float maxX = Math.min(sceneMax, cameraX + fogRadius);
		float maxZ = Math.min(sceneMax, cameraZ + fogRadius);
		glUniform4f(uniFogBounds, minX, minZ, maxX, maxZ);
		glUniform1f(uniColorblindIntensity, config.colorBlindIntensity());

		// Brightness happens to also be stored in the texture provider, so we use that
		TextureProvider textureProvider = client.getTextureProvider();
		glUniform1f(uniBrightness, (float) textureProvider.getBrightness());
		glUniform1f(uniTerrainShadowLift, (!gpuComparison() && config.darkTileCorrection()) ? config.shadowLift() / 100f : 0f);
		float smoothing = config.terrainSmoothing() / 100f;
		glUniform1f(uniLandSmoothing, (!gpuComparison() && config.landSmoothingEnabled()) ? smoothing : 0f);
		glUniform1f(uniWaterSmoothing, (!gpuComparison() && config.waterSmoothingEnabled()) ? smoothing : 0f);
		glUniform1f(uniSmoothBanding, config.smoothBanding() ? 0f : 1f);
		glUniform1f(uniTextureLightMode, Ints.constrainToRange((gpuComparison() ? 0 : config.brightTexturesStrength()), 0, 100) / 100f);
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			// avoid textures animating during loading
			glUniform1i(uniTick, client.getGameCycle() & 127);
		}

		// Calculate projection matrix
		final float scale = client.getScale();
		final float[] pitchRotation = Mat4.rotateX(cameraPitch);
		drawGapBackground = glGapBackgroundProgram != 0 && (!gpuComparison() && config.experimentGapFiller());
		glUniform1i(uniWaterWhiteShoreline, config.waterWhiteShoreline()
			&& !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_WATERLINES) ? 1 : 0);
		glUniform3f(uniShorelineStyle, Ints.constrainToRange(config.shorelineIntensity(), 0, 100) / 100f,
			Ints.constrainToRange(config.shorelineWidth(), 1, 12), Ints.constrainToRange(config.shorelineSoftness(), 0, 100) / 100f);
		glUniform4f(uniShorelineViewport, viewportX + viewportPixelWidth * 0.5f,
			viewportY + viewportPixelHeight * 0.5f, viewportPixelWidth * 0.5f, viewportPixelHeight * 0.5f);
		glUniform1i(uniLavaEnabled, (!gpuComparison() && config.enableLava()) ? 1 : 0);
		long lavaNow = System.nanoTime();
		if ((!gpuComparison() && config.enableLava()) && lastLavaFrameNanos != 0)
		{
			double elapsed = Math.min((lavaNow - lastLavaFrameNanos) * 1e-9, 0.1);
			lavaPhase = (lavaPhase + elapsed * LavaSettings.speed(config.lavaBubbleSpeed())) % 4096.0;
		}
		lastLavaFrameNanos = (!gpuComparison() && config.enableLava()) ? lavaNow : 0;
		glUniform1f(uniLavaTime, (float) lavaPhase);
		float bubbleSize = LavaSettings.size(config.lavaBubbleSize());
		glUniform1f(uniLavaMinSize, bubbleSize * 0.9f);
		glUniform1f(uniLavaSize, bubbleSize * 1.1f);
		glUniform1f(uniLavaBandSpread, WaterSettings.scaled(config.lavaBandSpread(), 2f, 1f, 0.4f));
		glUniform1f(uniLavaBrightness, LavaSettings.brightness(config.lavaBrightness()));
		glUniform1f(uniLavaDarkSpotFrequency, Ints.constrainToRange(config.lavaDarkSpotFrequency(), 0, 100) / 100f);
		glUniform1f(uniLavaBubbleCoverage, Ints.constrainToRange(config.lavaBubbleCoverage(), 0, 100) / 100f);
		glUniform1i(uniLavaTerrainShading, config.removeLavaShadows() ? 0 : 1);
		java.awt.Color crustColor = config.lavaCrustColor();
		java.awt.Color edgeColor = config.lavaEdgeColor();
		glUniform3f(uniLavaEdgeCrustColor, crustColor.getRed() / 255f, crustColor.getGreen() / 255f, crustColor.getBlue() / 255f);
		glUniform3f(uniLavaEdgeColor, edgeColor.getRed() / 255f, edgeColor.getGreen() / 255f, edgeColor.getBlue() / 255f);
		glUniform1f(uniLavaEdgeSolidWorld, Ints.constrainToRange(config.lavaEdgeSolidWorld(), 0, 128));
		glUniform3f(uniLavaEdgeStyle,
			config.lavaEdgeEnabled() ? Ints.constrainToRange(config.lavaCrustWidthWorld(), 0, 128) : 0f,
			config.lavaEdgeEnabled() ? Ints.constrainToRange(config.lavaInnerWidthWorld(), 0, 128) : 0f,
			Ints.constrainToRange(config.lavaEdgeFade(), 0, 100) / 100f);
		glUniform2f(uniWaterOrigin, scene.getBaseX() * Perspective.LOCAL_TILE_SIZE, scene.getBaseY() * Perspective.LOCAL_TILE_SIZE);
		glUniform1i(uniWaterPass, drawStylizedWater ? 1 : 0);
		if (drawStylizedWater)
		{
			int waterOpacity = Ints.constrainToRange(config.waterOpacity(), 0, 100);
			boolean backdropDebug = (BuildInfo.DEVELOPER_TOOLS && config.waterBackdropDebug());
			waterTransmits = waterOpacity < 100;
			waterProfileTransmission = !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_TRANSMISSION);
			captureWaterBackdropColor = waterTransmits && waterProfileTransmission && !backdropDebug;
			glUniform1i(uniWaterProfileTransmission, waterProfileTransmission ? 1 : 0);
			glUniform1f(uniWaterOpacity, waterOpacity / 100f);
			glUniform1f(uniWaterOpaqueDepth, WaterSettings.scaled(config.waterOpaqueDepth(), 62.5f, 125, 187.5f) * (Perspective.LOCAL_TILE_SIZE / 100f));
			glUniform1f(uniWaterHighlightIntensity, Ints.constrainToRange(config.waterHighlightIntensity(), 0, 100) / 100f);
			glUniform4f(uniWaterRippleStyle,
				config.waterWaves() && !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_RIPPLES)
					? Ints.constrainToRange(config.waterRippleIntensity(), 0, 1000) / 100f : 0f,
				Ints.constrainToRange(config.waterRippleFrequency(), 0, 1000) / 100f,
				Ints.constrainToRange(config.waterRippleLength(), 0, 1000) / 100f,
				Ints.constrainToRange(config.waterRippleBanding(), 0, 1000) / 100f);
			float minRippleSize = Ints.constrainToRange(config.waterRippleMinSize(), 0, 1000) / 100f;
			float maxRippleSize = Ints.constrainToRange(config.waterRippleMaxSize(), 0, 1000) / 100f;
			glUniform2f(uniWaterRippleSize, Math.min(minRippleSize, maxRippleSize), Math.max(minRippleSize, maxRippleSize));
			glUniform1f(uniWaterRippleBandLayers, Ints.constrainToRange(config.waterRippleBandLayers(), 0, 1000));
			int minRippleSides = Ints.constrainToRange(config.waterRippleMinSides(), 3, 6);
			int maxRippleSides = Ints.constrainToRange(config.waterRippleMaxSides(), 3, 6);
			glUniform2i(uniWaterRippleSides, Math.min(minRippleSides, maxRippleSides), Math.max(minRippleSides, maxRippleSides));
			glUniform1f(uniWaterRippleMerge, Ints.constrainToRange(config.waterRippleMerge(), 0, 1000) / 100f);
			glUniform1f(uniWaterRippleHighlightSize, Ints.constrainToRange(config.waterRippleHighlightSize(), 0, 1000) / 100f);
			int waterlineTypes = (config.waterObjectWaterlines()
				? (1 << AoObjectType.GAME_OBJECT) | (1 << AoObjectType.WALL) | (1 << AoObjectType.DECORATION) : 0)
				| (config.waterActorWaterlines() ? (1 << AoObjectType.PLAYER) | (1 << AoObjectType.NPC) : 0);
			if (waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_WATERLINES)) waterlineTypes = 0;
			glUniform1ui(uniWaterlineTypes, waterlineTypes);
			glUniform4f(uniWaterView, viewportY + viewportPixelHeight * 0.5f,
				viewportHeight / (scale * viewportPixelHeight), -pitchRotation[5], -pitchRotation[6]);
			glUniform2f(uniWaterViewHorizontal, viewportX + viewportPixelWidth * 0.5f,
				viewportWidth / (scale * viewportPixelWidth));
			glUniform2f(uniWaterDepthDecode, glCapabilities.OpenGL45 ? 0f : 0.5f, glCapabilities.OpenGL45 ? 100f : 50f);
			glUniform1i(uniWaterBackdropDebug, backdropDebug ? 1 : 0);
			glUniform3f(uniShallowsStyle,
				config.waterShorelineShallows() && !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_SHALLOWS)
					? Ints.constrainToRange(config.shallowsIntensity(), 0, 100) / 100f : 0f,
				WaterSettings.scaled(config.shallowsDepth(), 125, 250, 375) * (Perspective.LOCAL_TILE_SIZE / 100f),
				WaterSettings.scaled(config.shallowsReach(), 62.5f, 125, 187.5f) * (Perspective.LOCAL_TILE_SIZE / 100f));
			glUniform1i(uniShallowsBands, 3);
			glUniform1f(uniWaterBrightness, WaterSettings.brightness(config.waterBrightness()));
			glUniform1i(uniWaterTerrainShading, config.removeWaterShadows() ? 0 : 1);
			long now = System.nanoTime();
			if (lastWaterFrameNanos != 0)
			{
				// Avoid a large step after a loading stall.
				double seconds = Math.min((now - lastWaterFrameNanos) * 1e-9, 0.1);
				double speed = Ints.constrainToRange(config.waterMotionSpeed(), 0, 200) / 100.0;
				waterSurfaceTime = (waterSurfaceTime + seconds * speed) % WATER_ANIMATION_PERIOD;
			}
			lastWaterFrameNanos = now;
			glUniform1f(uniWaterAnimationTime, (float) waterSurfaceTime);
		}
		else
		{
			lastWaterFrameNanos = 0;
		}
		sceneEffects.setViewport(viewportX, viewportY, viewportPixelWidth, viewportPixelHeight,
			scale * viewportPixelWidth / viewportWidth, scale * viewportPixelHeight / viewportHeight, pitchRotation);
		float[] yawRotation = Mat4.rotateY(cameraYaw);
		sceneEffects.setRimBounds(minX - cameraX, minZ - cameraZ, maxX - cameraX, maxZ - cameraZ, yawRotation);
		float[] projectionMatrix = Mat4.scale(scale, scale, 1);
		Mat4.mul(projectionMatrix, Mat4.projection(viewportWidth, viewportHeight, 50));
		Mat4.mul(projectionMatrix, pitchRotation);
		Mat4.mul(projectionMatrix, yawRotation);
		Mat4.mul(projectionMatrix, Mat4.translate(-cameraX, -cameraY, -cameraZ));
		glUniformMatrix4fv(uniWorldProj, false, projectionMatrix);
		if (drawGapBackground)
		{
			gapBackgroundProjection = projectionMatrix;
			gapBackgroundBounds[0] = minX;
			gapBackgroundBounds[1] = minZ;
			gapBackgroundBounds[2] = maxX;
			gapBackgroundBounds[3] = maxZ;
		}
		if (drawStylizedWater)
		{
			waterBackdrop.setProjection(projectionMatrix, viewportX, viewportY, viewportPixelWidth, viewportPixelHeight);
		}

		glUniformMatrix4fv(uniEntityProj, false, IDENTITY);

		glUniform4i(uniEntityTint, 0, 0, 0, 0);

		// Bind uniforms
		glUniformBlockBinding(glProgram, uniBlockMain, 0);
		glUniform1i(uniTextures, 1); // texture sampler array is bound to texture1

		// Enable face culling
		glEnable(GL_CULL_FACE);

		// Enable blending
		glEnable(GL_BLEND);
		glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE);

		// Enable depth testing
		glDepthFunc(GL_GREATER);
		glEnable(GL_DEPTH_TEST);

		drawSkybox(scene, sky, cameraX, cameraY, cameraZ, viewportY, viewportPixelHeight, viewportHeight, scale, pitchRotation);

		checkGLErrors();
	}

	private void drawSkybox(Scene scene, int sky, float cameraX, float cameraY, float cameraZ,
		int viewportY, int viewportPixelHeight, int viewportHeight, float scale, float[] pitchRotation)
	{
		Model skybox = scene.getSkybox();
		int clearColor = skybox == null ? sky : 0;
		sceneClearColor[0] = (clearColor >> 16 & 0xff) / 255f;
		sceneClearColor[1] = (clearColor >> 8 & 0xff) / 255f;
		sceneClearColor[2] = (clearColor & 0xff) / 255f;
		glClearBufferfv(GL_COLOR, 0, sceneClearColor);
		if (hasSceneSurface())
		{
			glClearBufferuiv(GL_COLOR, 1, EMPTY_SURFACE);
		}
		glClearDepth(0d);
		glClear(GL_DEPTH_BUFFER_BIT);
		if (skybox == null)
		{
			if ((!gpuComparison() && config.skyAtmosphere()) && !skyColorEditor.isCave())
			{
				glDisable(GL_DEPTH_TEST);
				glDisable(GL_BLEND);
				// The screen quad is clockwise; scene face culling would discard it.
				glDisable(GL_CULL_FACE);
				glColorMaski(1, false, false, false, false);
				glUseProgram(glSkyProgram);
				glUniform3f(uniSkyHorizon,
					(sky >> 16 & 0xff) / 255f, (sky >> 8 & 0xff) / 255f, (sky & 0xff) / 255f);
				glUniform1f(uniSkyGradient,
					Ints.constrainToRange(config.skyGradient(), -100, 100) / 100f);
				glUniform4f(uniSkyView, viewportY + viewportPixelHeight * 0.5f,
					viewportHeight / (scale * viewportPixelHeight), -pitchRotation[5], -pitchRotation[6]);
				glBindVertexArray(vaoUiHandle);
				glDrawArrays(GL_TRIANGLE_FAN, 0, 4);
				glBindVertexArray(0);
				glColorMaski(1, true, true, true, true);
				glEnable(GL_CULL_FACE);
				glEnable(GL_DEPTH_TEST);
				glEnable(GL_BLEND);
				glUseProgram(glProgram);
			}
			return;
		}

		int size = skybox.getFaceCount() * 3 * VAO.VERT_SIZE;
		RenderThread rt = rts[0];
		VAO o = rt.vaoO.get(size);
		rt.modelUploader.uploadTempModel(skybox, 0, 0, 0, 0,
			(int) cameraX, (int) cameraY, (int) cameraZ, o.vbo.vb, 0);

		float[] skyboxProjection = Mat4.translate(cameraX, cameraY, cameraZ);
		o.addRange(skyboxProjection, scene, Renderable.RENDERMODE_UNSORTED_NO_DEPTH);

		rt.vaoO.draw();

		glUniformMatrix4fv(uniEntityProj, false, IDENTITY);
	}

	@Override
	public void postSceneDraw(Scene scene)
	{
		if (drawContext(scene) == null) return;
		if (scene.getWorldViewId() == WorldView.TOPLEVEL)
		{
			if (traceWindmill)
			{
				String status = windmillDraw == null ? "no drawDynamic callback" : windmillDraw;
				if (!status.equals(lastWindmillDraw))
				{
					log.debug("Windmill sails: {} (scene roof mode {}, native override {})",
						status, scene.getRoofRemovalMode(), nativeRoofOverride);
					lastWindmillDraw = status;
				}
			}
			else
			{
				lastWindmillDraw = null;
			}
			postDrawToplevel();
			drawingRootScene = false;
		}
		else
		{
			glUniform4i(uniEntityTint, 0, 0, 0, 0);
			glUniformMatrix4fv(uniEntityProj, false, IDENTITY);
		}
	}

	private void postDrawToplevel()
	{
		drawExperimentalBackground();
		drawWater();
		if (drawStylizedWater)
		{
			waterBackdrop.unbind();
		}
		glDisable(GL_BLEND);
		glDisable(GL_CULL_FACE);
		glDisable(GL_DEPTH_TEST);

		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, awtContext.getFramebuffer(false));
		sceneFboValid = true;
	}

	private void blitSceneFbo()
	{
		rendererProfile.beginStage(7);
		int defaultFbo = awtContext.getFramebuffer(false);
		glBindFramebuffer(GL_READ_FRAMEBUFFER, fboScene);
		glBindFramebuffer(GL_DRAW_FRAMEBUFFER, defaultFbo);
		glBlitFramebuffer(0, 0, sceneWidth, sceneHeight, 0, 0, sceneWidth, sceneHeight,
			GL_COLOR_BUFFER_BIT, GL_NEAREST);

		// Reset
		glBindFramebuffer(GL_READ_FRAMEBUFFER, defaultFbo);
		rendererProfile.endStage();
		if (hasSceneSurface())
		{
			int sources = ambientOcclusionSources();
			float aoIntensity = (!gpuComparison() && config.ambientOcclusionEnabled()) ? Ints.constrainToRange(config.ambientOcclusionStrength(), 0, 100) / 100f : 0f;
			float rimIntensity = Ints.constrainToRange(config.rimLightingStrength(), 0, 100) / 100f;
			sceneEffects.draw(fboScene, sceneSurfaceTexture, defaultFbo, sceneWidth, sceneHeight,
				vaoUiHandle, glCapabilities.OpenGL45, sources,
				aoIntensity, Ints.constrainToRange(config.ambientOcclusionSoftness(), 0, 100) / 100f,
				(!gpuComparison() && config.rimLightingEnabled()) ? rimIntensity : 0f,
				(!gpuComparison() && config.rimActors()) ? rimIntensity : 0f,
				Ints.constrainToRange(config.rimLightingWidth(), 1, 4),
				config.rimTerrainGap(), rendererProfile);
		}

		checkGLErrors();
	}

	private int ambientOcclusionSources()
	{
		return (config.aoWalls() ? AoObjectType.WALL : 0)
			| (config.aoDecorations() ? AoObjectType.DECORATION : 0)
			| (config.aoGroundDecorations() ? AoObjectType.GROUND_DECORATION : 0)
			| (config.aoGameObjects() ? AoObjectType.GAME_OBJECT : 0);
	}

	@Override
	public void drawZoneOpaque(Projection entityProjection, Scene scene, int zx, int zz)
	{
		SceneContext ctx = drawContext(scene);
		if (ctx == null)
		{
			return;
		}

		Zone z = ctx.zones[zx][zz];
		if (!z.initialized)
		{
			return;
		}

		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? (SCENE_OFFSET >> 3) : 0;
		var fadingRoofs = ctx == root ? roofOpening.byRoof : java.util.Collections.<Integer, RoofOpening.Opening>emptyMap();
		glActiveTexture(GL_TEXTURE4);
		glUniform1i(uniShorelineHasSegments, (!gpuComparison() && config.enableLava()) && config.lavaEdgeEnabled() && z.bindLavaSegments() ? 1 : 0);
		glActiveTexture(GL_TEXTURE0);
		z.renderOpaque(zx - offset, zz - offset, ctx.minLevel, ctx.level, ctx.maxLevel, ctx.hideRoofIds,
			fadingRoofs, false);
		if (drawGapBackground && scene.getWorldViewId() == WorldView.TOPLEVEL
			&& ctx.minLevel == 0 && z.backgroundEnd > z.backgroundStart)
		{
			gapBackgroundZones[gapBackgroundZoneCount++] = zx * NUM_ZONES + zz;
		}
		if (drawStylizedWater && z.waterBounds != null
			&& waterBackdrop.includeWater(z.waterBounds, (zx - offset) << 10, (zz - offset) << 10,
				ctx == root ? null : ctx.waterProjection))
		{
			if (waterZoneCount == waterZones.size()) waterZones.add(new WaterZone());
			WaterZone entry = waterZones.get(waterZoneCount++);
			entry.zone = z;
			entry.context = ctx;
			entry.scene = scene;
			entry.x = zx - offset;
			entry.z = zz - offset;
		}
	}

	private void drawExperimentalBackground()
	{
		if (gapBackgroundZoneCount == 0) return;
		glUseProgram(glGapBackgroundProgram);
		glUniformMatrix4fv(uniGapBackgroundProjection, false, gapBackgroundProjection);
		glUniform4fv(uniGapBackgroundBounds, gapBackgroundBounds);
		// Reversed depth: draw only into untouched background pixels so even
		// descending stairs stay in front of the patch at every visible pixel.
		glDepthRange(Float.MIN_NORMAL, Float.MIN_NORMAL);
		glDisable(GL_CULL_FACE);
		int offset = SCENE_OFFSET >> 3;
		for (int i = 0; i < gapBackgroundZoneCount; i++)
		{
			int x = gapBackgroundZones[i] / NUM_ZONES, z = gapBackgroundZones[i] % NUM_ZONES;
			root.zones[x][z].renderBackground(x - offset, z - offset, uniGapBackgroundBase);
		}
		gapBackgroundZoneCount = 0;
		glEnable(GL_CULL_FACE);
		glDepthRange(0, 1);
		glUseProgram(glProgram);
	}

	private static final int ALPHA_ZSORT_CLOSE = 2048;

	private static final class WaterZone
	{
		private Zone zone;
		private SceneContext context;
		private Scene scene;
		private int x, z;
	}

	private void clearWaterZones()
	{
		for (int i = 0; i < waterZoneCount; i++)
		{
			WaterZone entry = waterZones.get(i);
			entry.zone = null;
			entry.context = null;
			entry.scene = null;
		}
		waterZoneCount = 0;
	}

	private void drawWater()
	{
		if (waterZoneCount == 0)
		{
			return;
		}
		int defaultFramebuffer = awtContext.getFramebuffer(false);
		rendererProfile.beginStage(0);
		boolean contactShallows = config.waterShorelineShallows() && config.shallowsIntensity() > 0 && config.waterOpacity() < 100
			&& !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_SHALLOWS);
		waterBackdrop.capture(fboScene, sceneWidth, sceneHeight, defaultFramebuffer, captureWaterBackdropColor, contactShallows);
		rendererProfile.endStage();
		rendererProfile.beginStage(3);
		waterBackdrop.bindForWater();
		glUniform1i(uniWaterPass, 2);
		replayWaterZones();
		rendererProfile.endStage();
		rendererProfile.beginStage(4);
		waterBackdrop.prepareAlpha(fboScene, defaultFramebuffer, uniWaterCopyBounds, uniWaterCopyCount);
		glUniform1i(uniWaterPass, 3);
		glUniformMatrix4fv(uniEntityProj, false, IDENTITY);
		glUniform4i(uniEntityTint, 0, 0, 0, 0);
		clearWaterZones();
		rendererProfile.endStage();
	}

	private void replayWaterZones()
	{
		boolean whiteShoreline = config.waterWhiteShoreline() && config.shorelineIntensity() > 0
			&& !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_WATERLINES);
		boolean tintShallows = config.waterShorelineShallows() && config.shallowsIntensity() > 0 && config.waterOpacity() < 100
			&& !waterProfileDisabled(GraphicsModConfig.WaterProfileMode.NO_SHALLOWS);
		glActiveTexture(GL_TEXTURE4);
		Scene lastScene = null;
		for (int i = 0; i < waterZoneCount; i++)
		{
			WaterZone waterZone = waterZones.get(i);
			SceneContext context = waterZone.context;
			Scene scene = waterZone.scene;
			if (scene != lastScene)
			{
				glUniformMatrix4fv(uniEntityProj, false, context.projection);
				glUniform4i(uniEntityTint, scene.getOverrideHue(), scene.getOverrideSaturation(), scene.getOverrideLuminance(), scene.getOverrideAmount());
				lastScene = scene;
			}
			glUniform1i(uniShorelineHasSegments, (whiteShoreline || tintShallows) && waterZone.zone.bindShorelineSegments() ? 1 : 0);
			waterZone.zone.renderOpaque(waterZone.x, waterZone.z, context.minLevel, context.level, context.maxLevel, context.hideRoofIds,
				context == root ? roofOpening.byRoof : java.util.Collections.emptyMap(), true);
		}
		glBindTexture(GL_TEXTURE_2D, 0);
		glActiveTexture(GL_TEXTURE0);
	}

	@Override
	public void drawZoneAlpha(Projection entityProjection, Scene scene, int level, int zx, int zz)
	{
		SceneContext ctx = drawContext(scene);
		if (ctx == null)
		{
			return;
		}

		Zone z = ctx.zones[zx][zz];
		if (!z.initialized)
		{
			return;
		}

		int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? (SCENE_OFFSET >> 3) : 0;
		int dx = ctx.cameraX - ((zx - offset) << 10);
		int dz = ctx.cameraZ - ((zz - offset) << 10);
		boolean close = dx * dx + dz * dz < ALPHA_ZSORT_CLOSE * ALPHA_ZSORT_CLOSE;

		if (level == 0)
		{
			z.alphaSort(zx - offset, zz - offset, ctx.cameraX, ctx.cameraY, ctx.cameraZ);
			z.multizoneLocs(scene, zx - offset, zz - offset, ctx.cameraX, ctx.cameraZ, ctx.zones);
		}

		RenderThread rt = rts[0];
		z.renderAlpha(rt.modelUploader, zx - offset, zz - offset, cameraYaw, cameraPitch, ctx.minLevel, ctx.level, ctx.maxLevel, level, ctx.hideRoofIds,
			ctx == root ? roofOpening.byRoof : java.util.Collections.emptyMap(), !close || (scene.getOverrideAmount() > 0));
	}

	@Override
	public void drawPass(Projection projection, Scene scene, int pass)
	{
		SceneContext ctx = drawContext(scene);
		if (ctx == null)
		{
			return;
		}

		if (pass == DrawCallbacks.PASS_OPAQUE)
		{
			if (scene.getWorldViewId() == WorldView.TOPLEVEL)
			{
				drawExperimentalBackground();
				for (int i = 0; i < rts.length; ++i) // NOPMD: ForLoopCanBeForeach
				{
					rts[i].vaoO.draw();
				}
				rendererProfile.endStage();
				drawWater();
			}
			else
			{
				glUniformMatrix4fv(uniEntityProj, false, IDENTITY);
			}
		}
		else if (pass == DrawCallbacks.PASS_ALPHA)
		{
			if (scene.getWorldViewId() == WorldView.TOPLEVEL) rendererProfile.endStage();
			for (int x = 0; x < ctx.sizeX; ++x)
			{
				for (int z = 0; z < ctx.sizeZ; ++z)
				{
					Zone zone = ctx.zones[x][z];
					zone.removeTemp();
				}
			}
		}
		else if (pass == DrawCallbacks.PRE_PASS_ALPHA)
		{
			if (scene.getWorldViewId() == WorldView.TOPLEVEL) rendererProfile.beginStage(6);
			for (int i = 0; i < rts.length; ++i)
			{
				rts[i].vaoA.unmap();
			}

			glUniformMatrix4fv(uniEntityProj, false, ctx.projection);
			glUniform4i(uniEntityTint, scene.getOverrideHue(), scene.getOverrideSaturation(), scene.getOverrideLuminance(), scene.getOverrideAmount());
		}

		checkGLErrors();
	}

	private static boolean showsModel(SceneContext ctx, TileObject object, int x, int z)
	{
		RegionManager.Area area = ctx.visibleRegion;
		return area == null || area.shows(ctx.areaMapping,
			Math.floorDiv(x, Perspective.LOCAL_TILE_SIZE), Math.floorDiv(z, Perspective.LOCAL_TILE_SIZE), object.getPlane());
	}

	@Override
	public void drawDynamic(int renderThreadId, Projection worldProjection, Scene scene, TileObject tileObject, Renderable r, Model m, int orient, int x, int y, int z)
	{
		SceneContext ctx = drawContext(scene);
		if (ctx == null)
		{
			return;
		}

		boolean trace = traceWindmill && scene.getWorldViewId() == WorldView.TOPLEVEL
			&& tileObject.getId() == ObjectID.FAI_VARROCK_WINDMILL_MILLSAIL;
		if (!showsModel(ctx, tileObject, x, z) || !renderCallbackManager.drawObject(scene, tileObject))
		{
			if (trace) windmillDraw = "filtered by map visibility or render callback";
			return;
		}

		int roofId = 0;
		RoofOpening.Opening opening = null;
		if (scene.getWorldViewId() == WorldView.TOPLEVEL && tileObject.getPlane() > ctx.level && !roofOpening.byRoof.isEmpty())
		{
			int tileX = tileObject.getX() >> 7;
			int tileZ = tileObject.getY() >> 7;
			if (tileObject instanceof GameObject)
			{
				tileX = ((GameObject) tileObject).getSceneMinLocation().getX();
				tileZ = ((GameObject) tileObject).getSceneMinLocation().getY();
			}
			roofId = dynamicRoofId(scene.getRoofs(), scene.getExtendedTileSettings(),
				tileObject.getPlane(), ctx.level, tileX + SCENE_OFFSET, tileZ + SCENE_OFFSET);
			if (roofId == 0)
			{
				roofId = clientUploader.roofEdgeGroup(scene, tileObject.getPlane(),
					tileX + SCENE_OFFSET, tileZ + SCENE_OFFSET);
			}
			opening = roofOpening.byRoof.get(roofId);
			if (opening != null && opening.isFullyHidden())
			{
				if (trace) windmillDraw = "hidden with custom roof group " + roofId;
				return;
			}
		}

		if (trace) windmillDraw = "accepted for rendering (custom roof group " + roofId
			+ ", fading " + (opening != null) + ")";
		int size = m.getFaceCount() * 3 * VAO.VERT_SIZE;
		int aoType = AoObjectType.isLavaFlow(tileObject.getId(), r)
			? AoObjectType.LAVA_FLOW : AoObjectType.of(tileObject);
		aoType = AoObjectType.withoutWaterline(tileObject.getId(), aoType);
		if (m.getFaceTransparencies() == null)
		{
			RenderThread rt = rts[renderThreadId + 1];
			VAO o = rt.vaoO.get(size);
			if (o == null)
			{
				return;
			}

			rt.modelUploader.uploadTempModel(m, orient, x, y, z,
				ctx.cameraX, ctx.cameraY, ctx.cameraZ, o.vbo.vb, aoType);
			o.addRange(ctx.projection, scene, 0, opening);
		}
		else
		{
			m.calculateBoundsCylinder();

			RenderThread rt = rts[renderThreadId + 1];
			VAO o = rt.vaoO.get(size);
			VAO a = rt.vaoA.get(size);
			if (o == null || a == null)
			{
				return;
			}

			ModelUploader sorter = rt.modelUploader;

			int start = a.vbo.vb.position();
			try
			{
				sorter.uploadSortedModel(rt, worldProjection, m, orient, x, y, z,
					ctx.cameraX, ctx.cameraY, ctx.cameraZ, o.vbo.vb, a.vbo.vb, false, aoType);
			}
			catch (Exception ex)
			{
				log.debug("error drawing entity", ex);
			}
			int end = a.vbo.vb.position();

			o.addRange(ctx.projection, scene, 0, opening);

			if (end > start)
			{
				int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? SCENE_OFFSET : 0;
				int zx = (x >> 10) + (offset >> 3);
				int zz = (z >> 10) + (offset >> 3);
				Zone zone = ctx.zones[zx][zz];

				// level is checked prior to this callback being run, in order to cull clickboxes, but
				// tileObject.getPlane()>maxLevel if visbelow is set - lower the object to the max level
				int plane = Math.min(ctx.maxLevel, tileObject.getPlane());
				// renderable modelheight is typically not set here because DynamicObject doesn't compute it on the returned model
				zone.addTempAlphaModel(a.vao, start, end, plane, x & 1023, y, z & 1023, roofId);
			}
		}
	}

	// Use the same tile, bridge and visibility rules as SceneUploader.
	static int dynamicRoofId(int[][][] roofs, byte[][][] settings, int plane, int currentLevel, int x, int z)
	{
		if (plane <= currentLevel || plane < 0 || plane >= roofs.length || settings.length <= 1
			|| x < 0 || x >= settings[1].length || z < 0 || z >= settings[1][x].length)
		{
			return 0;
		}
		int mapLevel = plane + ((settings[1][x][z] & Constants.TILE_FLAG_BRIDGE) != 0 ? 1 : 0);
		if (mapLevel <= 0 || mapLevel >= settings.length || mapLevel - 1 >= roofs.length
			|| x >= settings[mapLevel].length || z >= settings[mapLevel][x].length
			|| x >= roofs[mapLevel - 1].length || z >= roofs[mapLevel - 1][x].length
			|| (settings[mapLevel][x][z] & Constants.TILE_FLAG_VIS_BELOW) != 0)
		{
			return 0;
		}
		return roofs[mapLevel - 1][x][z];
	}

	@Override
	public void drawTemp(Projection worldProjection, Scene scene, GameObject gameObject, Model m, int orient, int x, int y, int z)
	{
		SceneContext ctx = drawContext(scene);
		if (ctx == null)
		{
			return;
		}

		if (!showsModel(ctx, gameObject, x, z) || !renderCallbackManager.drawObject(scene, gameObject))
		{
			return;
		}

		Renderable renderable = gameObject.getRenderable();
		int size = m.getFaceCount() * 3 * VAO.VERT_SIZE;
		int renderMode = renderable.getRenderMode();
		int aoType;
		if (renderable instanceof Player)
		{
			aoType = AoObjectType.PLAYER;
		}
		else if (renderable instanceof NPC)
		{
			aoType = AoObjectType.NPC;
		}
		else
		{
			aoType = renderable instanceof Actor || renderMode == Renderable.RENDERMODE_SORTED_NO_DEPTH
				? 0 : AoObjectType.GAME_OBJECT;
		}
		if (AoObjectType.isLavaFlow(gameObject.getId(), renderable)) aoType = AoObjectType.LAVA_FLOW;
		aoType = AoObjectType.withoutWaterline(gameObject.getId(), aoType);
		if (renderMode == Renderable.RENDERMODE_SORTED_NO_DEPTH || m.getFaceTransparencies() != null || m.getTransparency() != 0)
		{
			RenderThread rt = rts[0];
			VAO o = rt.vaoO.get(size);
			VAO a = rt.vaoA.get(size);
			ModelUploader uploader = rt.modelUploader;

			int start = a.vbo.vb.position();
			m.calculateBoundsCylinder();
			try
			{
				uploader.uploadSortedModel(rt, worldProjection, m, orient, x, y, z,
					ctx.cameraX, ctx.cameraY, ctx.cameraZ, o.vbo.vb, a.vbo.vb,
					renderMode == Renderable.RENDERMODE_SORTED_NO_DEPTH, aoType);
			}
			catch (Exception ex)
			{
				log.debug("error drawing entity", ex);
			}
			int end = a.vbo.vb.position();

			o.addRange(ctx.projection, scene, renderMode == Renderable.RENDERMODE_SORTED_NO_DEPTH ? renderMode : 0);

			if (end > start)
			{
				int offset = scene.getWorldViewId() == WorldView.TOPLEVEL ? (SCENE_OFFSET >> 3) : 0;
				int zx = (gameObject.getX() >> 10) + offset;
				int zz = (gameObject.getY() >> 10) + offset;
				Zone zone = ctx.zones[zx][zz];
				int plane = Math.min(ctx.maxLevel, gameObject.getPlane());
				zone.addTempAlphaModel(a.vao, start, end, plane, x & 1023, y - renderable.getModelHeight() /* to render players over locs */, z & 1023, -1);
			}
		}
		else
		{
			RenderThread rt = rts[0];
			VAO o = rt.vaoO.get(size);
			ModelUploader uploader = rt.modelUploader;
			uploader.uploadTempModel(m, orient, x, y, z,
				ctx.cameraX, ctx.cameraY, ctx.cameraZ, o.vbo.vb, aoType);
			o.addRange(ctx.projection, scene, 0);
		}
	}

	@Override
	public void invalidateZone(Scene scene, int zx, int zz)
	{
		SceneContext ctx = context(scene);
		if (ctx == null || ctx.scene != scene)
		{
			return;
		}

		Zone z = ctx.zones[zx][zz];
		if (!z.invalidate)
		{
			z.invalidate = true;
			log.debug("Zone invalidated: wx={} x={} z={}", scene.getWorldViewId(), zx, zz);
		}
	}

	@Subscribe
	public void onPostClientTick(PostClientTick event)
	{
		if (client.getDrawCallbacks() != this)
		{
			return;
		}
		WorldView wv = client.getTopLevelWorldView();
		if (wv == null)
		{
			areaPlayerScene = null;
			areaPlayerPosition = null;
			return;
		}

		if (client.getGameState() == GameState.LOGGED_IN)
		{
			Scene scene = wv.getScene();
			SceneContext activeScene = scene == null ? null : context(scene);
			if (activeScene != null) sceneReloadRequested = false;
			if (scene != null && activeScene == null && !sceneUploads.containsKey(WorldView.TOPLEVEL))
			{
				if (!sceneReloadRequested)
				{
					sceneReloadRequested = true;
					log.warn("The active scene has no GPU buffers. Reloading the scene.");
					requestSceneReload();
				}
				else
				{
					log.error("The active scene still has no GPU buffers after reloading. Returning rendering to RuneLite.");
					returnRenderingToRuneLite(rendererGeneration, true);
				}
				return;
			}

			Player player = client.getLocalPlayer();
			LocalPoint playerLocal = player == null ? null : player.getLocalLocation();
			LocalPoint local = RegionManager.toMainWorld(wv, playerLocal);
			int plane = wv.getPlane();
			if (scene != null && local != null)
			{
				skyColorEditor.updateCurrent(scene, local, plane, playerLocal.getWorldView());
			}
			if (updateAreaPlayerPosition(scene, local, plane) && activeScene != null)
			{
				boolean hideMaps = (!gpuComparison() && config.hideUnrelatedMaps());
				boolean fillGaps = (!gpuComparison() && config.experimentGapFiller());
				RegionManager.Area region = hideMaps || fillGaps
					? regionManager.activeRegion(scene, activeScene.areaMapping, areaPlayerPosition) : null;
				if (activeScene.visibleRegion != (hideMaps ? region : null) || activeScene.gapRegion != (fillGaps ? region : null))
				{
					requestSceneReload();
				}
			}
		}

		if (!gpuComparison() && config.roofMode() != GraphicsModConfig.RoofMode.OFF)
		{
			refreshNativeRoofState(client.getGameState());
			refreshRooftopTraversal(wv);
			syncRoofMode(wv.getScene());
		}
		rebuild(wv);
		for (WorldEntity we : wv.worldEntities())
		{
			wv = we.getWorldView();
			rebuild(wv);
		}
	}

	private boolean updateAreaPlayerPosition(Scene scene, LocalPoint local, int plane)
	{
		WorldPoint previous = areaPlayerPosition;
		if (local == null || scene == null)
		{
			areaPlayerScene = null;
			areaPlayerPosition = null;
			return false;
		}

		int x = scene.getBaseX() + local.getSceneX();
		int y = scene.getBaseY() + local.getSceneY();
		if (scene == areaPlayerScene && previous != null
			&& previous.getX() == x && previous.getY() == y && previous.getPlane() == plane)
		{
			return false;
		}

		areaPlayerScene = scene;
		areaPlayerPosition = new WorldPoint(x, y, plane);
		return true;
	}

	private void rebuild(WorldView view)
	{
		SceneContext context = context(view);
		if (context == null)
		{
			return;
		}
		int worldViewId = view.getId();
		// The incoming scene may still reference zones from the current scene.
		if (sceneUploads.containsKey(worldViewId)) return;
		Scene scene = view.getScene();
		if (scene != context.scene) return;
		for (int x = 0; x < context.sizeX; x++)
		{
			for (int z = 0; z < context.sizeZ; z++)
			{
				Zone previous = context.zones[x][z];
				if (!previous.invalidate)
				{
					continue;
				}

				assert previous.initialized;
				Zone replacement = new Zone();
				boolean uploaded = false;
				try
				{
					Zone.Geometry geometry = clientUploader.buildZone(scene, replacement, x, z,
						context.visibleRegion, context.gapRegion, context.areaMapping);
					replacement.uploadStatic(geometry);
					uploaded = true;
				}
				catch (RuntimeException e)
				{
					// A later invalidation can retry the rebuild without retrying every client tick.
					previous.invalidate = false;
					previous.dirty = true;
					log.debug("Unable to rebuild zone wv={} x={} z={}", worldViewId, x, z, e);
					continue;
				}
				finally
				{
					if (!uploaded) replacement.free();
				}
				replacement.initialized = true;
				replacement.dirty = true;
				context.zones[x][z] = replacement;
				context.roofIndex = null;
				previous.free();

				log.debug("Rebuilt zone wv={} x={} z={}", worldViewId, x, z);
			}
		}
	}

	private void prepareInterfaceTexture(int canvasWidth, int canvasHeight)
	{
		if (canvasWidth != lastCanvasWidth || canvasHeight != lastCanvasHeight)
		{
			lastCanvasWidth = canvasWidth;
			lastCanvasHeight = canvasHeight;

			glBindTexture(GL_TEXTURE_2D, interfaceTexture);
			glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, canvasWidth, canvasHeight, 0, GL_BGRA, GL_UNSIGNED_BYTE, 0);
			glBindTexture(GL_TEXTURE_2D, 0);
		}

		final BufferProvider bufferProvider = client.getBufferProvider();
		final int[] pixels = bufferProvider.getPixels();
		final int width = bufferProvider.getWidth();
		final int height = bufferProvider.getHeight();

		glBindBuffer(GL_PIXEL_UNPACK_BUFFER, interfacePbo);
		glBufferData(GL_PIXEL_UNPACK_BUFFER, (long) width * height * Integer.BYTES, GL_STREAM_DRAW);
		ByteBuffer interfaceBuf = glMapBuffer(GL_PIXEL_UNPACK_BUFFER, GL_WRITE_ONLY);
		if (interfaceBuf != null)
		{
			interfaceBuf
				.asIntBuffer()
				.put(pixels, 0, width * height);
			glUnmapBuffer(GL_PIXEL_UNPACK_BUFFER);
		}
		else
		{
			glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
			return;
		}
		glBindTexture(GL_TEXTURE_2D, interfaceTexture);
		glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, 0);
		glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
		glBindTexture(GL_TEXTURE_2D, 0);
	}

	@Override
	public void draw(int overlayColor)
	{
		final GameState gameState = client.getGameState();
		if (gameState == GameState.STARTING)
		{
			return;
		}

		final TextureProvider textureProvider = client.getTextureProvider();
		if (textureArrayId == -1 && textureProvider != null)
		{
			// lazy init textures as they may not be loaded at plugin start.
			// this will return -1 and retry if not all textures are loaded yet, too.
			textureArrayId = textureManager.initTextureArray(textureProvider);
			if (textureArrayId > -1)
			{
				textureAnimations = textureManager.computeTextureAnimations(textureProvider);
				uploadTextureAnimations();
			}
		}

		final int canvasHeight = client.getCanvasHeight();
		final int canvasWidth = client.getCanvasWidth();

		rendererProfile.beginStage(8);
		prepareInterfaceTexture(canvasWidth, canvasHeight);
		rendererProfile.endStage();

		glClearColor(0, 0, 0, 1);
		glClear(GL_COLOR_BUFFER_BIT);

		if (sceneFboValid)
		{
			blitSceneFbo();
		}

		// Texture on UI
		rendererProfile.beginStage(9);
		drawUi(overlayColor, canvasHeight, canvasWidth);
		rendererProfile.endStage();
		rendererProfile.end();

		try
		{
			awtContext.swapBuffers();
		}
		catch (RuntimeException ex)
		{
			// this is always fatal
			if (!canvas.isValid())
			{
				// this might be AWT shutting down on VM shutdown, ignore it
				return;
			}

			log.error("Unable to present the frame. Returning rendering to RuneLite.", ex);
			returnRenderingToRuneLite(rendererGeneration, false);
			return;
		}

		drawManager.processDrawComplete(this::screenshot);

		glBindFramebuffer(GL_FRAMEBUFFER, awtContext.getFramebuffer(false));

		checkGLErrors();
	}

	private void drawUi(final int overlayColor, final int canvasHeight, final int canvasWidth)
	{
		glEnable(GL_BLEND);
		glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
		glBindTexture(GL_TEXTURE_2D, interfaceTexture);

		// Use the texture bound in the first pass
		final UIScalingMode uiScalingMode = config.uiScalingMode();
		glUseProgram(glUiProgram);
		glUniform1i(uniTex, 0);
		glUniform2i(uniTexSourceDimensions, canvasWidth, canvasHeight);
		glUniform4f(uniUiAlphaOverlay,
			(overlayColor >> 16 & 0xFF) / 255f,
			(overlayColor >> 8 & 0xFF) / 255f,
			(overlayColor & 0xFF) / 255f,
			(overlayColor >>> 24) / 255f
		);
		glUniform1f(uniUiColorblindIntensity, config.colorBlindIntensity());

		final GraphicsConfiguration graphicsConfiguration = clientUI.getGraphicsConfiguration();
		final AffineTransform t = graphicsConfiguration.getDefaultTransform();

		if (client.isStretchedEnabled())
		{
			Dimension dim = client.getStretchedDimensions();
			glDpiAwareViewport(0, 0, dim.width, dim.height);
			glUniform2i(uniTexTargetDimensions, getScaledValue(t.getScaleX(), dim.width), getScaledValue(t.getScaleY(), dim.height));
		}
		else
		{
			glDpiAwareViewport(0, 0, canvasWidth, canvasHeight);
			glUniform2i(uniTexTargetDimensions, getScaledValue(t.getScaleX(), canvasWidth), getScaledValue(t.getScaleY(), canvasHeight));
		}

		// Set the sampling function used when stretching the UI.
		// This is probably better done with sampler objects instead of texture parameters, but this is easier and likely more portable.
		// See https://www.khronos.org/opengl/wiki/Sampler_Object for details.
		// GL_NEAREST makes sampling for bicubic/xBR simpler, so it should be used whenever linear/hybrid isn't
		final int function = uiScalingMode == UIScalingMode.LINEAR || uiScalingMode == UIScalingMode.HYBRID ? GL_LINEAR : GL_NEAREST;
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, function);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, function);

		// Texture on UI
		glBindVertexArray(vaoUiHandle);
		glDrawArrays(GL_TRIANGLE_FAN, 0, 4);

		// Reset
		glBindTexture(GL_TEXTURE_2D, 0);
		glBindVertexArray(0);
		glUseProgram(0);
		glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
		glDisable(GL_BLEND);
	}

	/**
	 * Convert the front framebuffer to an Image
	 *
	 * @return
	 */
	private Image screenshot()
	{
		int width = client.getCanvasWidth();
		int height = client.getCanvasHeight();

		if (client.isStretchedEnabled())
		{
			Dimension dim = client.getStretchedDimensions();
			width = dim.width;
			height = dim.height;
		}

		final GraphicsConfiguration graphicsConfiguration = clientUI.getGraphicsConfiguration();
		final AffineTransform t = graphicsConfiguration.getDefaultTransform();
		width = getScaledValue(t.getScaleX(), width);
		height = getScaledValue(t.getScaleY(), height);

		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();

		glReadBuffer(awtContext.getBufferMode());
		glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, pixels);

		// glReadPixels returns rows bottom-up, flip them to top-down
		int[] row = new int[width];
		for (int y0 = 0, y1 = height - 1; y0 < y1; ++y0, --y1)
		{
			System.arraycopy(pixels, y0 * width, row, 0, width);
			System.arraycopy(pixels, y1 * width, pixels, y0 * width, width);
			System.arraycopy(row, 0, pixels, y1 * width, width);
		}

		return image;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged gameStateChanged)
	{
		if (client.getDrawCallbacks() != this)
		{
			return;
		}
		GameState state = gameStateChanged.getGameState();
		if (state == GameState.LOADING || state.getState() < GameState.LOADING.getState())
		{
			skyColorEditor.sceneLoading();
			roofOpening.sceneLoading();
		}
		if (client.isClientThread()) refreshNativeRoofState(state);
		if (state.getState() < GameState.LOADING.getState())
		{
			areaPlayerScene = null;
			areaPlayerPosition = null;
			// this is to avoid scene fbo blit when going from <loading to >=loading,
			// but keep it when doing >loading to loading
			sceneFboValid = false;
			sceneReloadRequested = false;
			roofOpening.reset();
			roofTraceOverlay.clear();
			resetRooftopTraversal();
		}
		if (state == GameState.STARTING)
		{
			if (textureArrayId != -1)
			{
				textureManager.freeTextureArray(textureArrayId);
			}
			textureArrayId = -1;
			textureAnimations = null;
			lastAnisotropicFilteringLevel = -1;
		}
	}

	@Override
	public void loadScene(WorldView worldView, Scene scene)
	{
		int generation = rendererGeneration;
		int worldViewId = scene.getWorldViewId();
		boolean onClientThread = client.isClientThread();
		SceneUpload upload = new SceneUpload(scene, generation);
		runSceneLoadOnClientThread(() ->
		{
			if (generation != rendererGeneration || client.getDrawCallbacks() != this)
			{
				upload.cancelled = true;
				return;
			}
			cancelSceneUpload(worldViewId);
			upload.uploader = onClientThread ? clientUploader : mapUploader;
			if (worldViewId == WorldView.TOPLEVEL)
			{
				upload.previousContext = root;
			}
			sceneUploads.put(worldViewId, upload);
		});

		try
		{
			if (upload.cancelled) return;
			if (worldViewId == WorldView.TOPLEVEL)
			{
				prepareTopLevelUpload(upload);
			}
			else
			{
				upload.zones = new Zone[worldView.getSizeX() >> 3][worldView.getSizeY() >> 3];
			}
			buildSceneGeometry(upload);
			upload.ready = !upload.cancelled && generation == rendererGeneration;
		}
		finally
		{
			if (!upload.ready)
			{
				clientThread.invoke(() ->
				{
					sceneUploads.remove(worldViewId, upload);
				});
			}
		}
	}

	private void cancelSceneUpload(int worldViewId)
	{
		SceneUpload upload = sceneUploads.remove(worldViewId);
		if (upload != null) upload.cancelled = true;
	}

	private void prepareTopLevelUpload(SceneUpload upload)
	{
		Scene scene = upload.scene;
		SceneContext ctx = upload.previousContext;
		Scene prev = ctx.scene;

		RegionManager.Mapping areaMapping = RegionManager.Mapping.forScene(scene);
		boolean hideMaps = (!gpuComparison() && config.hideUnrelatedMaps());
		boolean fillGaps = (!gpuComparison() && config.experimentGapFiller());
		RegionManager.Area region = hideMaps || fillGaps ? regionManager.activeRegion(scene, areaMapping, areaPlayerPosition) : null;
		RegionManager.Area visibleRegion = hideMaps ? region : null;
		RegionManager.Area gapRegion = fillGaps ? region : null;

		final int SCENE_ZONES = NUM_ZONES;

		Zone[][] newZones = upload.zones = new Zone[SCENE_ZONES][SCENE_ZONES];
		upload.visibleRegion = visibleRegion;
		upload.gapRegion = gapRegion;
		upload.areaMapping = areaMapping;
		final GameState gameState = client.getGameState();
		if (prev != null && prev.isInstance() == scene.isInstance()
			&& ctx.visibleRegion == visibleRegion
			&& ctx.gapRegion == gapRegion
			&& gameState == GameState.LOGGED_IN)
		{
			int dx = scene.getBaseX() - prev.getBaseX() >> 3;
			int dy = scene.getBaseY() - prev.getBaseY() >> 3;
			int[][][] prevTemplates = prev.getInstanceTemplateChunks();
			int[][][] curTemplates = scene.getInstanceTemplateChunks();

			int[][][] prids = prev.getRoofs();
			int[][][] nrids = scene.getRoofs();

			for (int x = 0; x < SCENE_ZONES && !upload.cancelled && upload.generation == rendererGeneration; ++x)
			{
				next:
				for (int z = 0; z < SCENE_ZONES; ++z)
				{
					int ox = x + dx;
					int oz = z + dy;

					// Reused the old zone if it is also in the new scene, except for the edges, to work around
					// tile blending, (edge) shadows, sharelight, etc.
					if (canReuse(ctx.zones, ox, oz))
					{
						if (scene.isInstance())
						{
							// Convert from modified chunk coordinates to Jagex chunk coordinates
							int jx = x - (SCENE_OFFSET / 8);
							int jz = z - (SCENE_OFFSET / 8);
							int jox = ox - (SCENE_OFFSET / 8);
							int joz = oz - (SCENE_OFFSET / 8);
							// Check Jagex chunk coordinates are within the Jagex scene
							if (jx >= 0 && jx < Constants.SCENE_SIZE / 8 && jz >= 0 && jz < Constants.SCENE_SIZE / 8)
							{
								if (jox >= 0 && jox < Constants.SCENE_SIZE / 8 && joz >= 0 && joz < Constants.SCENE_SIZE / 8)
								{
									for (int level = 0; level < 4; ++level)
									{
										int prevTemplate = prevTemplates[level][jox][joz];
										int curTemplate = curTemplates[level][jx][jz];
										if (prevTemplate != curTemplate)
										{
											log.error("Instance template reuse mismatch! prev={} cur={}", prevTemplate, curTemplate);
											continue next;
										}
									}
								}
							}
						}

						Zone old = ctx.zones[ox][oz];
						assert old.initialized;

						if (old.dirty)
						{
							continue;
						}

						assert old.sizeO > 0 || old.sizeA > 0;

						if (!mapReusableRoofIds(prids, nrids, ox, oz, x, z, upload.roofChanges)) continue;

						upload.reused.add(old);

						newZones[x][z] = old;
					}
				}
			}
		}

	}

	static boolean mapReusableRoofIds(int[][][] previous, int[][][] next, int oldX, int oldZ,
		int newX, int newZ, Map<Integer, Integer> roofChanges)
	{
		// A rejected zone must leave the mapping from accepted zones intact.
		Map<Integer, Integer> candidate = new HashMap<>();
		for (int plane = 0; plane < previous.length; plane++)
		{
			for (int x = 0; x < Constants.CHUNK_SIZE; x++)
			{
				for (int z = 0; z < Constants.CHUNK_SIZE; z++)
				{
					int oldId = previous[plane][oldX * Constants.CHUNK_SIZE + x][oldZ * Constants.CHUNK_SIZE + z];
					int newId = next[plane][newX * Constants.CHUNK_SIZE + x][newZ * Constants.CHUNK_SIZE + z];
					if (oldId == 0 && newId == 0) continue;
					if (oldId == 0 || newId == 0) return false;
					Integer mapped = roofChanges.get(oldId);
					if (mapped == null) mapped = candidate.putIfAbsent(oldId, newId);
					if (mapped != null && mapped != newId) return false;
				}
			}
		}
		roofChanges.putAll(candidate);
		return true;
	}

	private void buildSceneGeometry(SceneUpload upload)
	{
		Stopwatch time = Stopwatch.createStarted();
		Zone[][] zones = upload.zones;
		upload.geometry = new Zone.Geometry[zones.length][];
		for (int x = 0; x < zones.length; x++)
		{
			upload.geometry[x] = new Zone.Geometry[zones[x].length];
			for (int z = 0; z < zones[x].length; z++)
			{
				if (upload.cancelled || upload.generation != rendererGeneration) return;
				if (zones[x][z] == null)
				{
					Zone zone = zones[x][z] = new Zone();
					upload.geometry[x][z] = upload.uploader.buildZone(upload.scene, zone, x, z,
						upload.visibleRegion, upload.gapRegion, upload.areaMapping);
				}
			}
		}
		log.debug("Scene geometry time {} reused {}", time, upload.reused.size());
	}

	private void runSceneLoadOnClientThread(Runnable action)
	{
		if (client.isClientThread())
		{
			action.run();
			return;
		}

		// The client thread owns pending scene registrations. Propagate failures to the map loader.
		CompletableFuture<Void> completion = new CompletableFuture<>();
		clientThread.invoke(() ->
		{
			try
			{
				action.run();
				completion.complete(null);
			}
			catch (RuntimeException | Error failure)
			{
				completion.completeExceptionally(failure);
				throw failure;
			}
		});
		completion.join();
	}

	private static boolean canReuse(Zone[][] zones, int zx, int zz)
	{
		// For tile blending, sharelight, and shadows to work correctly, the zones surrounding
		// the zone must be valid.
		for (int x = zx - 1; x <= zx + 1; ++x)
		{
			if (x < 0 || x >= NUM_ZONES)
			{
				return false;
			}
			for (int z = zz - 1; z <= zz + 1; ++z)
			{
				if (z < 0 || z >= NUM_ZONES)
				{
					return false;
				}
				Zone zone = zones[x][z];
				if (!zone.initialized)
				{
					return false;
				}
				if (zone.sizeO == 0 && zone.sizeA == 0)
				{
					return false;
				}
			}
		}
		return true;
	}

	@Override
	public void despawnWorldView(WorldView worldView)
	{
		int worldViewId = worldView.getId();
		if (worldViewId != WorldView.TOPLEVEL)
		{
			cancelSceneUpload(worldViewId);
			log.debug("WorldView despawn: {}", worldViewId);
			var sub = subs[worldViewId];
			if (sub == null)
			{
				return;
			}

			sub.free();
			subs[worldViewId] = null;
		}
	}

	@Override
	public void swapScene(Scene scene)
	{
		int worldViewId = scene.getWorldViewId();
		SceneUpload upload = sceneUploads.get(worldViewId);
		if (upload != null && upload.scene == scene && upload.ready && upload.generation == rendererGeneration)
		{
			sceneUploads.remove(worldViewId);
			publishScene(upload);
		}
	}

	private void publishScene(SceneUpload upload)
	{
		rendererProfile.free();
		long uploadStarted = BuildInfo.DEVELOPER_TOOLS && config.rendererProfile() && log.isDebugEnabled()
			? System.nanoTime() : 0;
		boolean uploaded = false;
		try
		{
			for (int x = 0; x < upload.zones.length; x++)
			{
				for (int z = 0; z < upload.zones[x].length; z++)
				{
					Zone zone = upload.zones[x][z];
					if (!zone.initialized)
					{
						zone.uploadStatic(upload.geometry[x][z]);
						zone.initialized = true;
					}
				}
				upload.geometry[x] = null;
			}
			uploaded = true;
			if (uploadStarted != 0)
			{
				log.debug("Renderer profile {} scene GPU upload submission {} ms",
					gpuComparison() ? "comparison" : "enhanced", (System.nanoTime() - uploadStarted) / 1_000_000.0);
			}
		}
		catch (RuntimeException e)
		{
			if (upload.scene.getWorldViewId() == WorldView.TOPLEVEL)
			{
				sceneFboValid = false;
				log.debug("Unable to upload the top-level scene", e);
			}
			else
			{
				log.debug("Unable to upload scene buffers for world view {}", upload.scene.getWorldViewId(), e);
			}
			return;
		}
		finally
		{
			if (!uploaded) upload.freeNewZones();
		}

		int worldViewId = upload.scene.getWorldViewId();
		if (worldViewId == WorldView.TOPLEVEL)
		{
			for (Zone[] row : root.zones)
			{
				for (Zone zone : row)
				{
					if (upload.reused.contains(zone))
					{
						zone.updateRoofs(upload.roofChanges);
					}
					else
					{
						zone.free();
					}
				}
			}
			root.zones = upload.zones;
			root.scene = upload.scene;
			root.areaMapping = upload.areaMapping;
			root.visibleRegion = upload.visibleRegion;
			root.gapRegion = upload.gapRegion;
			root.roofIndex = null;
			sceneReloadRequested = false;
			areaPlayerScene = null;
		}
		else
		{
			SceneContext previous = subs[worldViewId];
			subs[worldViewId] = new SceneContext(upload.scene, upload.zones);
			if (previous != null) previous.free();
		}
		checkGLErrors();
	}

	private int getScaledValue(final double scale, final int value)
	{
		return (int) (value * scale);
	}

	private void glDpiAwareViewport(final int x, final int y, final int width, final int height)
	{
		final GraphicsConfiguration graphicsConfiguration = clientUI.getGraphicsConfiguration();
		final AffineTransform t = graphicsConfiguration.getDefaultTransform();
		glViewport(
			getScaledValue(t.getScaleX(), x),
			getScaledValue(t.getScaleY(), y),
			getScaledValue(t.getScaleX(), width),
			getScaledValue(t.getScaleY(), height));
	}

	private int getDrawDistance()
	{
		return Ints.constrainToRange(config.drawDistance(), 0, MAX_DISTANCE);
	}

	private void checkGLErrors()
	{
		if (!log.isDebugEnabled())
		{
			return;
		}

		for (; ; )
		{
			int err = glGetError();
			if (err == GL_NO_ERROR)
			{
				return;
			}

			String errStr;
			switch (err)
			{
				case GL_INVALID_ENUM:
					errStr = "INVALID_ENUM";
					break;
				case GL_INVALID_VALUE:
					errStr = "INVALID_VALUE";
					break;
				case GL_INVALID_OPERATION:
					errStr = "INVALID_OPERATION";
					break;
				case GL_INVALID_FRAMEBUFFER_OPERATION:
					errStr = "INVALID_FRAMEBUFFER_OPERATION";
					break;
				default:
					errStr = "" + err;
					break;
			}

			log.debug("glGetError:", new Exception(errStr));
		}
	}

	@Subscribe
	private void onCommandExecuted(CommandExecuted event)
	{
		if (client.getDrawCallbacks() == this && event.getCommand().equals("gpumem"))
		{
			int totalSzKb = 0;
			for (int i = 0; i < rts.length; ++i)
			{
				RenderThread rt = rts[i];
				int szKb = rt.vaoO.size() + rt.vaoA.size();
				totalSzKb += szKb;
				log.info("RenderThread{}: {}kb", i, szKb);
			}
			log.info("Total: {}kb", totalSzKb);
		}
	}
}
