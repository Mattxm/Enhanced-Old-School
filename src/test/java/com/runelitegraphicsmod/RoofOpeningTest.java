package com.runelitegraphicsmod;

import net.runelite.api.coords.LocalPoint;

import com.runelitegraphicsmod.GraphicsModConfig.RoofEasing;
import org.junit.Test;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.runelite.client.plugins.roofremoval.RoofRemovalPlugin;
import net.runelite.api.Constants;
import net.runelite.api.MenuAction;
import net.runelite.api.coords.WorldPoint;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class RoofOpeningTest
{
	@Test
	public void mouseRayFollowsCameraAxes()
	{
		assertArrayEquals(new float[]{0f, 1f, 1f}, RoofOpening.mouseRay(0f, 1f, 0f, 0f), 0.0001f);
		assertArrayEquals(new float[]{-1f, 0f, 0f}, RoofOpening.mouseRay(0f, 0f, 0f, (float) (Math.PI / 2)), 0.0001f);
		assertArrayEquals(new float[]{0f, 1f, 0f}, RoofOpening.mouseRay(0f, 0f, (float) (Math.PI / 2), 0f), 0.0001f);
	}
	@Test
	public void teleportDetectionDistinguishesASnapFromRunning()
	{
		assertFalse(RoofOpening.isTeleport(8, 8, false, 20));
		assertFalse(RoofOpening.isTeleport(256, 0, false, 600));
		assertTrue(RoofOpening.isTeleport(128, 0, false, 20));
		assertTrue(RoofOpening.isTeleport(4096, 0, false, 1200));
		assertTrue(RoofOpening.isTeleport(0, 0, true, 20));
	}

	@Test
	public void teleportArrivalKeepsTheRoofHiddenUntilExit()
	{
		RoofOpening.Opening opening = new RoofOpening.Opening();
		opening.returning = true;
		opening.progress = 0.25f;
		opening.entryActive = true;
		opening.revealImmediately();
		assertTrue(RoofOpening.advanceBuilding(opening, true, 0, 0.25f, 250, 1000));
		assertEquals(1f, opening.progress, 0f);
		assertFalse(opening.returning);

		opening.wasEntryActive = true;
		opening.entryActive = false;
		assertTrue(RoofOpening.advanceBuilding(opening, false, 100_000_000L, 0.25f, 250, 1000));
		assertEquals(1f, opening.progress, 0f);
		opening.wasEntryActive = false;
		assertTrue(RoofOpening.advanceBuilding(opening, false, 350_000_000L, 0.25f, 250, 1000));
		assertEquals(0.75f, opening.progress, 0f);
	}

	@Test
	public void shortHoverCompletesBeforeReturnDelay()
	{
		RoofOpening.Opening opening = new RoofOpening.Opening();
		opening.hoverActive = true;
		assertTrue(RoofOpening.advanceBuilding(opening, true, 0, 0.25f, 100, 1000));
		opening.wasHoverActive = true;
		opening.hoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(opening, false, 100_000_000L, 0.25f, 100, 1000));
		opening.wasHoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(opening, false, 200_000_000L, 0.25f, 100, 1000));
		assertTrue(RoofOpening.advanceBuilding(opening, false, 300_000_000L, 0.25f, 100, 1000));
		assertTrue(opening.fullyRevealed);
		assertEquals(1f, opening.progress, 0.001f);
		assertTrue(RoofOpening.advanceBuilding(opening, false, 1_200_000_000L, 0.25f, 100, 1000));
		assertEquals(1f, opening.progress, 0.001f);
		assertTrue(RoofOpening.advanceBuilding(opening, false, 1_300_000_000L, 0.25f, 100, 1000));
		assertEquals(0.75f, opening.progress, 0.001f);
	}

	@Test
	public void entryAndHoverUseIndependentDelaysAndCanReactivate()
	{
		RoofOpening.Opening opening = new RoofOpening.Opening();
		opening.entryActive = opening.hoverActive = true;
		assertTrue(RoofOpening.advanceBuilding(opening, true, 0, 1f, 100, 1000));
		opening.wasEntryActive = opening.wasHoverActive = true;
		opening.entryActive = opening.hoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(opening, false, 100_000_000L, 0.25f, 100, 1000));
		opening.wasEntryActive = opening.wasHoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(opening, false, 300_000_000L, 0.25f, 100, 1000));
		assertEquals(1f, opening.progress, 0.001f);
		assertTrue(RoofOpening.advanceBuilding(opening, false, 1_100_000_000L, 0.25f, 100, 1000));
		assertTrue(opening.returning);
		opening.entryActive = true;
		assertTrue(RoofOpening.advanceBuilding(opening, true, 1_200_000_000L, 0.25f, 100, 1000));
		assertFalse(opening.returning);
		assertTrue(opening.fullyRevealed);
	}

	@Test
	public void linksEnclosedSectionsButNotAdjacentBuildings()
	{
		int[][] roofs = {
			{0, 0, 0, 0, 0, 0, 0},
			{0, 1, 1, 1, 1, 3, 0},
			{0, 1, 2, 2, 1, 3, 0},
			{0, 1, 2, 2, 1, 3, 0},
			{0, 1, 1, 1, 1, 3, 0},
			{0, 0, 0, 0, 0, 0, 0}
		};
		Map<Integer, Set<Integer>> links = new HashMap<>();
		RoofOpening.linkEnclosedGroups(roofs, links);
		assertTrue(links.get(1).contains(2));
		assertTrue(links.get(2).contains(1));
		assertFalse(links.get(1).contains(3));
		assertFalse(links.containsKey(3));
	}

	@Test
	public void doesNotLinkASectionWithAnOpenBoundary()
	{
		int[][] roofs = {{0, 0, 0, 0}, {0, 1, 2, 0}, {0, 1, 2, 0}, {0, 0, 0, 0}};
		Map<Integer, Set<Integer>> links = new HashMap<>();
		RoofOpening.linkEnclosedGroups(roofs, links);
		assertTrue(links.isEmpty());
	}

	@Test
	public void dynamicObjectUsesTheSameRoofAndBridgeRulesAsSceneTiles()
	{
		int[][][] roofs = new int[4][3][3];
		byte[][][] flags = new byte[4][3][3];
		roofs[0][1][1] = 7;
		roofs[1][1][1] = 9;
		assertEquals(7, GraphicsModPlugin.dynamicRoofId(roofs, flags, 1, 0, 1, 1));
		assertEquals(0, GraphicsModPlugin.dynamicRoofId(roofs, flags, 1, 1, 1, 1));
		flags[1][1][1] = (byte) Constants.TILE_FLAG_BRIDGE;
		assertEquals(9, GraphicsModPlugin.dynamicRoofId(roofs, flags, 1, 0, 1, 1));
		flags[2][1][1] = (byte) Constants.TILE_FLAG_VIS_BELOW;
		assertEquals(0, GraphicsModPlugin.dynamicRoofId(roofs, flags, 1, 0, 1, 1));
		assertEquals(0, GraphicsModPlugin.dynamicRoofId(roofs, flags, 1, 0, -1, 1));
	}

	@Test
	public void roofEdgeUsesOnlyAnUnambiguousAdjacentGroup()
	{
		int[][] roofs = {{0, 0, 0}, {0, 0, 0}, {0, 7, 0}};
		assertEquals(7, SceneUploader.uniqueAdjacentRoof(roofs, 1, 1));
		roofs[0][0] = 8;
		assertEquals(7, SceneUploader.uniqueAdjacentRoof(roofs, 1, 1));
		roofs[0][1] = 8;
		assertEquals(0, SceneUploader.uniqueAdjacentRoof(roofs, 1, 1));
		assertEquals(0, SceneUploader.uniqueAdjacentRoof(new int[3][3], 1, 1));
	}

	@Test
	public void mapsRoofIdsAcrossSceneShiftAndGroupSplit()
	{
		int[][][] oldRoofs = new int[1][5][5];
		int[][][] newRoofs = new int[1][5][5];
		oldRoofs[0][2][1] = 17;
		oldRoofs[0][3][1] = 17;
		oldRoofs[0][4][1] = 23;
		newRoofs[0][1][2] = 31;
		newRoofs[0][2][2] = 32;
		newRoofs[0][3][2] = 99;
		Map<Integer, Set<Integer>> mapping = RoofOpening.mapRoofIds(oldRoofs, newRoofs, -1, 1,
			new HashSet<>(Arrays.asList(17)));
		assertEquals(new HashSet<>(Arrays.asList(31, 32)), mapping.get(17));
		assertFalse(mapping.containsKey(23));
		assertTrue(RoofOpening.mapRoofIds(oldRoofs, newRoofs, 10, 10,
			new HashSet<>(Arrays.asList(17))).isEmpty());
	}

	@Test
	public void sceneShiftPreservesRevealAndReturnState()
	{
		RoofOpening.Opening old = new RoofOpening.Opening();
		old.progress = 1f;
		old.fullyRevealed = true; old.entryActive = true; old.hoverDeadline = 123456L;
		RoofOpening.Opening copy = RoofOpening.copyOpening(old);
		assertEquals(1f, copy.progress, 0f);
		assertTrue(copy.fullyRevealed);
		assertTrue(copy.entryActive);
		assertEquals(123456L, copy.hoverDeadline);
	}

	@Test
	public void sceneShiftPreservesCameraRevealSource()
	{
		RoofOpening.Opening old = new RoofOpening.Opening();
		old.cameraReveal = true;
		old.returnIndependently = true;

		RoofOpening.Opening copy = RoofOpening.copyOpening(old);
		assertTrue(copy.cameraReveal);
		assertTrue(copy.returnIndependently);
	}

	@Test
	public void cameraRevealNeverHoldsSharedRoofReturns()
	{
		RoofOpening.Opening hovered = new RoofOpening.Opening();
		hovered.revealImmediately();
		hovered.hoverDeadline = 100;
		RoofOpening.Opening camera = new RoofOpening.Opening();
		camera.cameraReveal = true;
		camera.hoverActive = true;
		camera.hoverDeadline = 1000;
		java.util.List<RoofOpening.Opening> openings = Arrays.asList(hovered, camera);

		RoofOpening.releaseReturnsOnEntry(openings);
		assertFalse(RoofOpening.hasActiveHover(openings));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 99));
		assertTrue(RoofOpening.startSynchronizedReturns(openings, false, 100));
		assertTrue(hovered.returning);
		assertFalse(camera.returning);
	}

	@Test
	public void runeLiteOverridesIncludeVarlamoreBazaarAndRespectPlane() throws Exception
	{
		try (InputStream stream = RoofRemovalPlugin.class.getResourceAsStream("overrides.jsonc"))
		{
			assertTrue("RuneLite's bundled roof corrections are available", stream != null);
			RoofFlagOverrides overrides = RoofFlagOverrides.fromJson(
				new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject());
			assertTrue(overrides.contains(6704, 0, 27, 41));
			assertTrue(overrides.contains(6704, 0, 28, 42));
			assertFalse(overrides.contains(6704, 1, 28, 42));
			assertFalse(overrides.contains(6704, 0, 29, 42));
		}
	}

	private static void updateProximity(RoofOpening opening, int[][][] roofs, int plane, int x, int z, int distance,
		float step, RoofEasing easing)
	{
		updateProximity(opening, roofs, plane, x, z, distance, step, easing, false);
	}

	private static void updateProximity(RoofOpening opening, int[][][] roofs, int plane, int x, int z, int distance,
		float step, RoofEasing easing, boolean immediate)
	{
		opening.updateProximityTargets(roofs, plane, x, z, distance, immediate);
		opening.advanceReveals(0, step, 0, 0, easing, false, plane, 0, 0);
	}

	@Test
	public void proximityRevealsWholeRoofsWithinTheTileCircleAndCachesTheResult()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[4][offset + 8][offset + 8];
		roofs[0][offset + 3][offset + 3] = 10; // below the player
		roofs[1][offset + 4][offset + 3] = 20; // one tile east
		roofs[2][offset + 4][offset + 4] = 30; // diagonally outside a one-tile circle
		RoofOpening opening = new RoofOpening();

		opening.byRoof.clear();
		updateProximity(opening, roofs, 1, 3, 3, 1, 0f, RoofEasing.LINEAR);
		assertEquals(Set.of(20), opening.byRoof.keySet());
		assertEquals(0f, opening.byRoof.get(20).coverage, 0f);

		roofs[1][offset + 4][offset + 3] = 40;
		opening.byRoof.clear();
		updateProximity(opening, roofs, 1, 3, 3, 1, 0.5f, RoofEasing.LINEAR);
		assertEquals(Set.of(20), opening.byRoof.keySet());
		assertEquals(0.5f, opening.byRoof.get(20).coverage, 0f);
		opening.byRoof.clear();
		updateProximity(opening, roofs, 1, 3, 3, 1, 0.5f, RoofEasing.LINEAR);
		assertTrue(opening.byRoof.get(20).isFullyHidden());

		opening.byRoof.clear();
		updateProximity(opening, roofs, 1, 4, 3, 1, 0.5f, RoofEasing.LINEAR);
		assertEquals(Set.of(20, 30, 40), opening.byRoof.keySet());
		assertEquals(0.5f, opening.byRoof.get(20).coverage, 0f);
		assertEquals(0.5f, opening.byRoof.get(30).coverage, 0f);
		opening.byRoof.clear();
		updateProximity(opening, roofs, 1, 4, 3, 1, 0.5f, RoofEasing.LINEAR);
		assertEquals(Set.of(30, 40), opening.byRoof.keySet());
	}

	@Test
	public void destinationAndProximityHandoffsKeepTheSameRoofHiddenAcrossOneTileGaps()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[2][offset + 8][offset + 8];
		roofs[0][offset + 3][offset + 3] = 10;
		RoofOpening renderer = new RoofOpening();
		renderer.updateProximityTargets(roofs, 0, 0, 3, 1, false);
		renderer.activateDestination(roofs, 0, new LocalPoint(3 * 128 + 64, 3 * 128 + 64));
		renderer.advanceReveals(0, 1f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		RoofOpening.Opening roof = renderer.byRoof.get(10);
		assertEquals(RoofOpening.RevealOwner.DESTINATION, roof.owner);
		assertTrue(roof.isFullyHidden());

		roof.destinationActive = false;
		renderer.byRoof.clear();
		updateProximity(renderer, roofs, 0, 1, 3, 1, 0.25f, RoofEasing.LINEAR);
		assertEquals(RoofOpening.RevealOwner.NONE, roof.owner);
		assertTrue(roof.isFullyHidden());

		renderer.byRoof.clear();
		renderer.updateProximityTargets(roofs, 0, 2, 3, 1, false);
		renderer.updateHoverDestinationHandoffs(roofs, 0, new LocalPoint(320, 448), true,
			null, () -> null, 600_000_000L, 1, 3);
		renderer.advanceReveals(600_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertSame(roof, renderer.byRoof.get(10));
		assertEquals(RoofOpening.RevealOwner.PROXIMITY, roof.owner);
		assertTrue(roof.isFullyHidden());

		renderer.byRoof.clear();
		renderer.updateProximityTargets(roofs, 0, 1, 3, 1, false);
		renderer.advanceReveals(1_200_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertEquals(RoofOpening.RevealOwner.NONE, roof.owner);
		assertEquals(0.75f, roof.coverage, 0f);
		assertTrue(roof.returning);

		renderer.byRoof.clear();
		renderer.activateDestination(roofs, 0, new LocalPoint(3 * 128 + 64, 3 * 128 + 64));
		renderer.advanceReveals(1_800_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertSame(roof, renderer.byRoof.get(10));
		assertEquals(RoofOpening.RevealOwner.DESTINATION, roof.owner);
		assertTrue(roof.isFullyHidden());
	}

	@Test
	public void destinationReleaseIsNotExtendedByMovementAwayFromTheRoof()
	{
		int o = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[2][o + 10][o + 10];
		roofs[0][o + 5][o + 3] = 10;
		LocalPoint oldDestination = new LocalPoint(5 * 128 + 64, 3 * 128 + 64);
		LocalPoint newDestination = new LocalPoint(64, 448);
		RoofOpening renderer = new RoofOpening();
		renderer.updateProximityTargets(roofs, 0, 1, 3, 1, false);
		renderer.activateDestination(roofs, 0, oldDestination);
		renderer.advanceReveals(0, 1f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		RoofOpening.Opening roof = renderer.byRoof.get(10);
		roof.destinationActive = false;
		renderer.advanceReveals(100_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		renderer.updateHoverDestinationHandoffs(roofs, 0, new LocalPoint(320, 448), true,
			newDestination, () -> newDestination, 600_000_000L, 3, 3);
		renderer.advanceReveals(600_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertTrue(roof.returning);
		assertEquals(0.75f, roof.coverage, 0f);
	}

	@Test
	public void pendingDestinationKeepsItsHoveredRoofHiddenUntilMovementOrCancellation()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[2][offset + 8][offset + 8];
		roofs[0][offset + 3][offset + 3] = 10;
		roofs[0][offset + 5][offset + 3] = 20;
		LocalPoint player = new LocalPoint(192, 448);
		LocalPoint destination = new LocalPoint(448, 448);
		LocalPoint unrelated = new LocalPoint(704, 448);
		RoofOpening renderer = new RoofOpening();
		renderer.updateProximityTargets(roofs, 0, 1, 3, 1, false);
		renderer.activateDestination(roofs, 0, destination);
		renderer.advanceReveals(0, 1f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		RoofOpening.Opening roof = renderer.byRoof.get(10);
		roof.destinationActive = false;
		roof.hoverActive = true;
		assertTrue(RoofOpening.advanceBuilding(roof, true, 0, 0.25f, 0, 0));
		roof.wasHoverActive = true;
		roof.hoverActive = false;

		renderer.updateHoverDestinationHandoffs(roofs, 0, player, false, null, () -> unrelated, 0, 1, 3);
		assertFalse(roof.hoverDestinationHandoff);
		assertFalse(renderer.byRoof.containsKey(20));
		renderer.updateHoverDestinationHandoffs(roofs, 0, player, false, null, () -> destination, 0, 1, 3);
		assertTrue(roof.hoverDestinationHandoff);
		assertFalse(roof.destinationActive);
		renderer.advanceReveals(300_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertTrue(roof.isFullyHidden());

		roof.wasHoverActive = false;
		renderer.updateHoverDestinationHandoffs(roofs, 0, player, false, null, () -> destination, 900_000_000L, 1, 3);
		renderer.advanceReveals(900_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertTrue(roof.isFullyHidden());
		assertFalse(roof.returning);

		renderer.activateDestination(roofs, 0, destination);
		renderer.updateHoverDestinationHandoffs(roofs, 0, player, true, destination, () -> destination, 950_000_000L, 1, 3);
		renderer.advanceReveals(950_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertEquals(RoofOpening.RevealOwner.DESTINATION, roof.owner);
		assertTrue(roof.isFullyHidden());
		assertFalse(roof.hoverDestinationHandoff);

		roof.destinationActive = false;
		roof.hoverActive = true;
		assertTrue(RoofOpening.advanceBuilding(roof, true, 1_000_000_000L, 0.25f, 0, 0));
		roof.hoverActive = false;
		renderer.updateHoverDestinationHandoffs(roofs, 0, player, false, null, () -> destination, 1_010_000_000L, 1, 3);
		renderer.advanceReveals(1_010_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertTrue(roof.hoverDestinationHandoff);
		renderer.updateHoverDestinationHandoffs(roofs, 0, player, false, null, () -> unrelated, 1_100_000_000L, 1, 3);
		renderer.advanceReveals(1_100_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertFalse(roof.hoverDestinationHandoff);
		assertTrue(roof.handoffUntilMovement);
		assertTrue(roof.isFullyHidden());

		renderer.updateHoverDestinationHandoffs(roofs, 0, new LocalPoint(320, 448), true,
			unrelated, () -> unrelated, 1_300_000_000L, 1, 3);
		renderer.advanceReveals(1_300_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertTrue(roof.handoffUntilMovement);
		assertTrue(roof.isFullyHidden());
		renderer.updateHoverDestinationHandoffs(roofs, 0, new LocalPoint(448, 448), true,
			unrelated, () -> unrelated, 1_850_000_000L, 1, 3);
		renderer.advanceReveals(1_850_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertTrue(roof.isFullyHidden());
		renderer.advanceReveals(2_500_000_000L, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertFalse(roof.handoffUntilMovement);
		assertTrue(roof.returning);
	}

	@Test
	public void proximityThenHoverThenDestinationKeepOneRevealUntilLastOwnerReleases()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[2][offset + 8][offset + 8];
		roofs[0][offset + 3][offset + 3] = 10;
		RoofOpening renderer = new RoofOpening();
		updateProximity(renderer, roofs, 0, 2, 3, 1, 0.5f, RoofEasing.LINEAR);

		RoofOpening.Opening roof = renderer.byRoof.get(10);
		roof.destinationActive = true;
		renderer.byRoof.clear();
		updateProximity(renderer, roofs, 0, 2, 3, 1, 0.25f, RoofEasing.LINEAR);
		assertEquals(0.75f, roof.coverage, 0f);
		assertEquals(RoofOpening.RevealOwner.PROXIMITY, roof.owner);

		roof.destinationActive = false;
		renderer.byRoof.clear();
		updateProximity(renderer, roofs, 0, 2, 3, 1, 0.25f, RoofEasing.LINEAR);
		assertTrue(roof.isFullyHidden());

		roof.hoverActive = true;
		roof.destinationActive = true;
		renderer.byRoof.clear();
		updateProximity(renderer, roofs, 0, 0, 3, 1, 0.25f, RoofEasing.LINEAR);
		assertEquals(roof, renderer.byRoof.get(10));
		assertEquals(RoofOpening.RevealOwner.HOVER, roof.owner);
		assertTrue(roof.isFullyHidden());

		roof.hoverActive = false;
		renderer.byRoof.clear();
		updateProximity(renderer, roofs, 0, 0, 3, 1, 0.25f, RoofEasing.LINEAR);
		assertEquals(RoofOpening.RevealOwner.DESTINATION, roof.owner);
		assertTrue(roof.isFullyHidden());

		roof.destinationActive = false;
		renderer.byRoof.clear();
		updateProximity(renderer, roofs, 0, 0, 3, 1, 0.25f, RoofEasing.LINEAR);
		assertTrue(roof.isFullyHidden());
		renderer.byRoof.clear();
		renderer.advanceReveals(RoofOpening.HANDOFF_GRACE_NANOS, 0.25f, 0, 0, RoofEasing.LINEAR, false, 0, 0, 0);
		assertEquals(0.75f, roof.coverage, 0f);
		assertTrue(roof.returning);
	}

	@Test
	public void proximityOnArrivalRevealsImmediatelyAndStillFadesDuringMovement()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[4][offset + 10][offset + 10];
		roofs[0][offset + 3][offset + 3] = 10;
		roofs[0][offset + 7][offset + 3] = 20;
		RoofOpening opening = new RoofOpening();
		updateProximity(opening, roofs, 0, 3, 3, 1, 0f, RoofEasing.LINEAR, true);
		assertTrue(opening.byRoof.get(10).isFullyHidden());

		opening.byRoof.clear();
		updateProximity(opening, roofs, 0, 7, 3, 1, 0f, RoofEasing.LINEAR, true);
		assertFalse(opening.byRoof.containsKey(10));
		assertTrue(opening.byRoof.get(20).isFullyHidden());

		opening.byRoof.clear();
		updateProximity(opening, roofs, 0, 5, 3, 1, 0.5f, RoofEasing.LINEAR, false);
		assertEquals(0.5f, opening.byRoof.get(20).coverage, 0f);
	}

	@Test
	public void proximityRevealsLinkedFloorsAndKeepsTheFadeAcrossSceneLoads()
	{
		int o = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] before = new int[4][o + 8][o + 8];
		int[][][] after = new int[4][o + 8][o + 8];
		before[0][o + 3][o + 3] = 10;
		before[0][o + 4][o + 3] = 10;
		before[1][o + 4][o + 3] = 20; // Linked upstairs, outside direct proximity.
		after[0][o + 2][o + 3] = 30;
		after[0][o + 3][o + 3] = 30;
		after[1][o + 3][o + 3] = 40;
		RoofOpening opening = new RoofOpening();
		opening.byRoof.clear();
		updateProximity(opening, before, 0, 2, 3, 1, 0f, RoofEasing.LINEAR);
		opening.byRoof.clear();
		updateProximity(opening, before, 0, 2, 3, 1, 1f, RoofEasing.LINEAR);
		assertTrue(opening.byRoof.get(20).isFullyHidden());
		opening.remapRoofs(before, after, -1, 0);
		assertEquals(Set.of(30, 40), opening.byRoof.keySet());
		assertTrue(opening.byRoof.get(40).isFullyHidden());
		opening.byRoof.clear();
		updateProximity(opening, after, 0, 1, 3, 1, 0.08f, RoofEasing.LINEAR);
		assertTrue(opening.byRoof.get(40).isFullyHidden());
	}

	@Test
	public void proximityAndCameraRevealsKeepTheStrongerCoverage()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[2][offset + 8][offset + 8];
		roofs[0][offset + 3][offset + 3] = 10;
		RoofOpening opening = new RoofOpening();
		RoofOpening.Opening camera = new RoofOpening.Opening();
		camera.coverage = 0.75f;
		opening.byRoof.put(10, camera);
		opening.byRoof.put(20, camera);

		updateProximity(opening, roofs, 0, 3, 3, 1, 0.5f, RoofEasing.LINEAR);
		assertEquals(camera, opening.byRoof.get(10));
		assertEquals(camera, opening.byRoof.get(20));
		updateProximity(opening, roofs, 0, 3, 3, 1, 0.5f, RoofEasing.LINEAR);
		assertTrue(opening.byRoof.get(10).isFullyHidden());
		assertEquals(camera, opening.byRoof.get(20));
	}

	@Test
	public void roofEasingChangesIntermediateCoverageAndPreservesEndpoints()
	{
		assertEquals(0.25f, RoofEasing.LINEAR.apply(0.25f), 0f);
		assertEquals(0.0625f, RoofEasing.EASE_IN.apply(0.25f), 0f);
		assertEquals(0.4375f, RoofEasing.EASE_OUT.apply(0.25f), 0f);
		assertEquals(0.15625f, RoofEasing.EASE_IN_OUT.apply(0.25f), 0f);
		for (RoofEasing easing : RoofEasing.values())
		{
			assertEquals(0f, easing.apply(0f), 0f);
			assertEquals(1f, easing.apply(1f), 0f);
		}
	}

	@Test
	public void onlyRooftopCourseNamesActivateCourseProtection()
	{
		assertTrue(GraphicsModPlugin.isRooftopCourseName("Varrock Rooftops"));
		assertTrue(GraphicsModPlugin.isRooftopCourseName("Seers' Village Rooftops"));
		assertFalse(GraphicsModPlugin.isRooftopCourseName("Agility Pyramid"));
		assertFalse(GraphicsModPlugin.isRooftopCourseName("No Course"));
		assertFalse(GraphicsModPlugin.isRooftopCourseName(null));
	}

	@Test
	public void rooftopTraversalSurvivesGapsAndPlaneChangesUntilThePlayerLeaves()
	{
		WorldPoint roof = new WorldPoint(100, 100, 1);
		WorldPoint gap = new WorldPoint(98, 99, 1);
		WorldPoint landing = new WorldPoint(98, 95, 3);
		assertTrue(GraphicsModPlugin.withinRooftopGap(roof, gap, 600_000_000L));
		assertTrue(GraphicsModPlugin.withinRooftopGap(roof, landing, 1_200_000_000L));
		assertFalse(GraphicsModPlugin.withinRooftopGap(null, gap, 0));
		assertFalse(GraphicsModPlugin.withinRooftopGap(roof, new WorldPoint(98, 94, 0), 0));
		assertFalse(GraphicsModPlugin.withinRooftopGap(roof, new WorldPoint(100, 91, 3), 1_800_000_000L));
		assertFalse(GraphicsModPlugin.withinRooftopGap(roof, gap, GraphicsModPlugin.ROOFTOP_GAP_GRACE_NANOS));
	}

	@Test
	public void rejectedZoneDoesNotReserveMappingsForLaterZones()
	{
		int[][][] previous = new int[4][16][8];
		int[][][] next = new int[4][16][8];
		previous[0][0][0] = previous[0][0][1] = previous[0][8][0] = 7;
		next[0][0][0] = 11;
		next[0][0][1] = next[0][8][0] = 12;
		var mapping = new java.util.HashMap<>(java.util.Map.of(5, 6));

		assertFalse(GraphicsModPlugin.mapReusableRoofIds(previous, next, 0, 0, 0, 0, mapping));
		assertEquals(java.util.Map.of(5, 6), mapping);
		assertTrue(GraphicsModPlugin.mapReusableRoofIds(previous, next, 1, 0, 1, 0, mapping));
		assertEquals(java.util.Map.of(5, 6, 7, 12), mapping);
	}

	@Test
	public void inheritedRoofCopiesDoNotCountAsOverheadCover()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[4][offset + 2][offset + 2];
		for (int plane = 0; plane < roofs.length; plane++) roofs[plane][offset][offset] = (plane << 28) | 1;

		assertTrue(RoofOpening.isStandingOnRoof(roofs, 1, 0, 0));
		assertTrue(RoofOpening.isStandingOnRoof(roofs, 2, 0, 0));
		assertFalse(RoofOpening.isStandingOnRoof(roofs, 0, 0, 0));
		assertFalse(RoofOpening.isStandingOnRoof(roofs, 1, 1, 0));

		roofs[1][offset][offset] = 2;
		assertFalse(RoofOpening.isStandingOnRoof(roofs, 1, 0, 0));
		roofs[1][offset][offset] = 0;
		assertTrue(RoofOpening.isStandingOnRoof(roofs, 1, 0, 0));
	}

	@Test
	public void objectHoverUsesTheRoofOfTheMenuEntryTile()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[2][offset + 8][offset + 8];
		roofs[0][offset + 4][offset + 5] = 17;
		roofs[1][offset + 4][offset + 5] = 22;
		assertEquals(17, RoofOpening.objectHoverRoofId(roofs, 0, MenuAction.GAME_OBJECT_FIRST_OPTION, 4, 5));
		assertEquals(22, RoofOpening.objectHoverRoofId(roofs, 1, MenuAction.EXAMINE_OBJECT, 4, 5));
		assertEquals(0, RoofOpening.objectHoverRoofId(roofs, 0, MenuAction.GAME_OBJECT_SECOND_OPTION, 3, 5));
		assertEquals(0, RoofOpening.objectHoverRoofId(roofs, 0, MenuAction.WALK, 4, 5));
		assertEquals(0, RoofOpening.objectHoverRoofId(roofs, 0, MenuAction.GAME_OBJECT_FIRST_OPTION, 1000, 5));
	}

	@Test
	public void bottomFloorObjectFootprintAndWallsFindTheirRoof()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET;
		int[][][] roofs = new int[1][offset + 6][offset + 6];
		roofs[0][offset + 3][offset + 3] = 17;
		assertEquals(17, RoofOpening.objectFootprintRoofId(roofs, 0, 2, 3, 3, 3));
		assertEquals(17, RoofOpening.wallHoverRoofId(roofs, 0, 2, 3));
		roofs[0][offset + 1][offset + 3] = 18;
		assertEquals(0, RoofOpening.wallHoverRoofId(roofs, 0, 2, 3));
		assertEquals(0, RoofOpening.objectFootprintRoofId(roofs, 0, 0, 0, 1, 1));
	}

	@Test
	public void cameraRevealIncludesConnectedLayersAboveThePlayer()
	{
		int[][][] roofs = new int[4][3][1];
		roofs[0][0][0] = 1;
		roofs[1][0][0] = 2;
		roofs[2][0][0] = 3;
		roofs[1][1][0] = 4;
		roofs[2][1][0] = 4;
		roofs[1][2][0] = 5;
		roofs[2][2][0] = 6;
		RoofOpening opening = new RoofOpening();
		opening.buildRoofLinks(roofs);
		assertEquals(Set.of(2, 3), opening.cameraRoofLayers(Arrays.asList(3, 4, 6), 1, 4, 6));
		assertEquals(Set.of(1, 2, 3), opening.cameraRoofLayers(Arrays.asList(3), 0, 0, 0));
	}

	@Test
	public void cameraProbeHitsTrianglesBetweenCameraAndTarget()
	{
		Zone[][] zones = cameraTestZones();
		int offset = GraphicsModPlugin.SCENE_OFFSET / Constants.CHUNK_SIZE;
		Zone zone = zones[offset][offset];
		zone.roofMeshes.add(roofTriangle(7, 200, -100, 64));
		zone.roofMeshes.add(roofTriangle(8, 400, -100, 64)); // At the target.
		zone.roofMeshes.add(roofTriangle(9, 450, -100, 64)); // Beyond the target.
		zone.roofMeshes.add(roofTriangle(10, 200, 100, 64)); // Beneath the camera path.
		RoofMesh.Index index = new RoofMesh.Index(zones);
		assertEquals(Set.of(7), index.trace(0, 0, -100, 80, 400, -100, 80));
		assertTrue(index.trace(0, 0, -45, 110, 400, -45, 110).isEmpty());
	}

	@Test
	public void diagonalRoofTraceKeepsSideLanesAcrossZoneBoundaries()
	{
		int offset = GraphicsModPlugin.SCENE_OFFSET / Constants.CHUNK_SIZE;
		Zone[][] zones = new Zone[offset + 3][offset + 3];
		for (Zone[] row : zones) Arrays.setAll(row, ignored -> new Zone());
		zones[offset + 1][offset + 1].roofMeshes.add(roofTriangle(7, 64, -100, 80));
		zones[offset + 1][offset + 1].roofMeshes.add(roofTriangle(8, 64, -100, 48));
		RoofMesh.Index index = new RoofMesh.Index(zones);
		assertEquals(Set.of(8), index.trace(0, 0, -100, 0, 2200, -100, 2200));
		assertEquals(Set.of(7, 8), index.trace(32, 0, -100, 0, 2200, -100, 2200));
		assertEquals(Set.of(7, 8), index.trace(32, 2200, -100, 2200, 0, -100, 0));
	}

	@Test
	public void buildingObjectMeshIsUsedForHoverOnly()
	{
		Zone[][] zones = cameraTestZones();
		int offset = GraphicsModPlugin.SCENE_OFFSET / Constants.CHUNK_SIZE;
		zones[offset][offset].hoverMeshes.add(roofTriangle(42, 200, -100, 64));
		RoofMesh.Index index = new RoofMesh.Index(zones);
		assertTrue(index.trace(0, 0, -100, 80, 400, -100, 80).isEmpty());
		assertEquals(Set.of(42), index.trace(0, 0, -100, 80, 400, -100, 80, true));
		assertTrue(index.trace(0, 0, -100, 200, 400, -100, 200, true).isEmpty());
	}

	@Test
	public void cameraProbeWidthReachDoesNotExtendVertically()
	{
		Zone[][] zones = cameraTestZones();
		int offset = GraphicsModPlugin.SCENE_OFFSET / Constants.CHUNK_SIZE;
		Zone zone = zones[offset][offset];
		zone.roofMeshes.add(roofTriangle(7, 200, -100, 96));
		zone.roofMeshes.add(roofTriangle(8, 200, 0, 96));
		RoofMesh.Index index = new RoofMesh.Index(zones);
		assertTrue(index.trace(0, 0, -100, 80, 400, -100, 80).isEmpty());
		assertEquals(Set.of(7), index.trace(32, 0, -100, 80, 400, -100, 80));
	}

	private static Zone[][] cameraTestZones()
	{
		int size = GraphicsModPlugin.SCENE_OFFSET / Constants.CHUNK_SIZE + 1;
		Zone[][] zones = new Zone[size][size];
		for (Zone[] row : zones) Arrays.setAll(row, ignored -> new Zone());
		return zones;
	}

	private static RoofMesh roofTriangle(int id, int x, int centerY, int z)
	{
		java.nio.IntBuffer buffer = java.nio.IntBuffer.allocate(3 * Zone.VERT_SIZE / Integer.BYTES);
		GpuIntBuffer vertices = new GpuIntBuffer(buffer);
		vertices.put22224(x, centerY - 64, z, 0);
		vertices.put2222(0, 0, 0, 0);
		vertices.put22224(x, centerY + 64, z, 0);
		vertices.put2222(0, 0, 0, 0);
		vertices.put22224(x, centerY, z + 64, 0);
		vertices.put2222(0, 0, 0, 0);
		return RoofMesh.fromVertices(id, buffer, 0, buffer.position());
	}

	@Test
	public void destinationHoldEndsWhenTheRouteChanges()
	{
		RoofOpening.Opening destination = new RoofOpening.Opening();
		destination.revealImmediately();
		destination.destinationActive = true;

		assertTrue(RoofOpening.advanceBuilding(destination, false, 1_000_000_000L, 0.25f, 250, 750));
		assertEquals(1f, destination.progress, 0f);
		assertFalse(destination.returning);

		destination.destinationActive = false;
		long releasedAt = 1_100_000_000L;
		assertTrue(RoofOpening.advanceBuilding(destination, false, releasedAt, 0.25f, 250, 750));
		assertEquals(1f, destination.progress, 0f);
		assertTrue(RoofOpening.advanceBuilding(destination, false,
			releasedAt + RoofOpening.HANDOFF_GRACE_NANOS, 0.25f, 250, 750));
		assertEquals(0.75f, destination.progress, 0f);
		assertTrue(destination.returning);
	}

	@Test
	public void destinationIsExcludedFromSynchronizedReturn()
	{
		RoofOpening.Opening destination = new RoofOpening.Opening();
		destination.revealImmediately();
		destination.destinationActive = true;
		destination.hoverActive = true;
		destination.hoverDeadline = 1_000;
		RoofOpening.Opening other = new RoofOpening.Opening();
		other.revealImmediately();
		other.hoverDeadline = 500;
		java.util.List<RoofOpening.Opening> openings = Arrays.asList(destination, other);

		assertFalse(RoofOpening.hasActiveHover(openings));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 400));
		assertTrue(RoofOpening.startSynchronizedReturns(openings, false, 500));
		assertTrue(other.returning);
		assertFalse(destination.returning);
	}

	@Test
	public void synchronizedReturnWaitsForAllRevealsAndBothDelays()
	{
		RoofOpening.Opening first = new RoofOpening.Opening();
		RoofOpening.Opening second = new RoofOpening.Opening();
		first.fullyRevealed = true;
		first.hoverDeadline = 100;
		second.hoverDeadline = 200;
		java.util.List<RoofOpening.Opening> openings = Arrays.asList(first, second);
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 300));
		second.fullyRevealed = true;
		assertFalse(RoofOpening.startSynchronizedReturns(openings, true, 300));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 150));
		assertTrue(RoofOpening.startSynchronizedReturns(openings, false, 200));
		assertTrue(first.returning);
		assertTrue(second.returning);
	}

	@Test
	public void newEntryReleasesPreviouslyWaitingRoofs()
	{
		RoofOpening.Opening entered = new RoofOpening.Opening();
		RoofOpening.Opening other = new RoofOpening.Opening();
		entered.entryActive = true;
		other.fullyRevealed = true;
		other.progress = 1f;
		RoofOpening.releaseReturnsOnEntry(Arrays.asList(entered, other));
		assertTrue(other.returnIndependently);
		assertTrue(RoofOpening.advanceBuilding(other, false, 10, 0.25f, 0, 0, other.returnIndependently));
		assertTrue(other.returning);
		assertEquals(0.75f, other.progress, 0.001f);
		entered.wasEntryActive = true;
		other.hoverActive = true;
		RoofOpening.releaseReturnsOnEntry(Arrays.asList(entered, other));
		assertFalse(other.returnIndependently);
	}

	@Test
	public void sharedWaitOnlyGatesTheStartOfAReturn()
	{
		RoofOpening.Opening waiting = new RoofOpening.Opening();
		waiting.fullyRevealed = true;
		waiting.progress = 1f;
		assertTrue(RoofOpening.advanceBuilding(waiting, false, 100, 0.25f, 0, 0, false));
		assertFalse(waiting.returning);
		assertEquals(1f, waiting.progress, 0.001f);

		RoofOpening.Opening returning = new RoofOpening.Opening();
		returning.returning = true;
		returning.progress = 0.5f;
		assertTrue(RoofOpening.advanceBuilding(returning, false, 100, 0.25f, 0, 0, false));
		assertEquals(0.25f, returning.progress, 0.001f);
		assertFalse(RoofOpening.advanceBuilding(returning, false, 200, 0.25f, 0, 0, false));
	}

	@Test
	public void sharedRoofReturnCountsDownWithoutEnteringAndPausesWhileHovering()
	{
		RoofOpening.Opening first = new RoofOpening.Opening();
		RoofOpening.Opening second = new RoofOpening.Opening();
		first.fullyRevealed = true;
		second.fullyRevealed = true;
		first.hoverDeadline = 1_000_000_000L;
		second.entryDeadline = 300_000_000L;
		java.util.List<RoofOpening.Opening> openings = Arrays.asList(first, second);
		second.hoverActive = true;
		assertTrue(RoofOpening.hasActiveHover(openings));
		RoofOpening.pauseReturnDeadlines(openings, 400_000_000L, 100_000_000L);
		assertEquals(1_100_000_000L, first.hoverDeadline);
		assertEquals(300_000_000L, second.entryDeadline); // Already expired before the hover.
		second.hoverActive = false;
		assertFalse(RoofOpening.hasActiveHover(openings));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 1_000_000_000L));
		assertTrue(RoofOpening.startSynchronizedReturns(openings, false, 1_100_000_000L));
		assertTrue(first.returning);
		assertTrue(second.returning);
	}

	@Test
	public void roofsHoveredFromInsideReturnTogetherAfterTheLastExternalHover()
	{
		RoofOpening.Opening occupied = new RoofOpening.Opening();
		occupied.entryActive = true;
		occupied.wasEntryActive = true;
		occupied.hoverActive = true;
		RoofOpening.Opening first = new RoofOpening.Opening();
		first.revealImmediately();
		RoofOpening.Opening second = new RoofOpening.Opening();
		second.revealImmediately();
		second.hoverActive = true;
		java.util.List<RoofOpening.Opening> openings = Arrays.asList(occupied, first, second);

		RoofOpening.releaseReturnsOnEntry(openings);
		assertFalse(first.returnIndependently);
		assertTrue(RoofOpening.hasActiveHover(openings));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, true, 900_000_000L));

		second.wasHoverActive = true;
		second.hoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(second, false, 1_000_000_000L, 0.25f, 0, 250, false));
		assertFalse(RoofOpening.hasActiveHover(openings));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 1_249_000_000L));
		assertTrue(RoofOpening.startSynchronizedReturns(openings, false, 1_250_000_000L));
		assertTrue(first.returning);
		assertTrue(second.returning);
		assertFalse(occupied.returning);
	}

	@Test
	public void cameraOnlyRevealDoesNotDelayHoveredRoofs()
	{
		RoofOpening.Opening hovered = new RoofOpening.Opening();
		hovered.revealImmediately();
		hovered.hoverDeadline = 250_000_000L;
		RoofOpening.Opening camera = new RoofOpening.Opening();
		camera.returnIndependently = true;
		camera.hoverActive = true;
		java.util.List<RoofOpening.Opening> openings = Arrays.asList(hovered, camera);

		assertFalse(RoofOpening.hasActiveHover(openings));
		assertFalse(RoofOpening.startSynchronizedReturns(openings, false, 249_000_000L));
		assertTrue(RoofOpening.advanceBuilding(camera, true, 250_000_000L, 1f, 0, 250));
		camera.wasHoverActive = true;
		camera.hoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(camera, false, 250_000_000L, 0.25f, 0, 250));
		assertTrue(RoofOpening.startSynchronizedReturns(openings, false, 250_000_000L));
		assertTrue(hovered.returning);
		assertFalse(camera.returning);

		camera.wasHoverActive = false;
		assertTrue(RoofOpening.advanceBuilding(camera, false, 500_000_000L, 0.25f, 0, 250));
		assertTrue(camera.returning);
	}

}
