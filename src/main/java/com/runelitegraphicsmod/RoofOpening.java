package com.runelitegraphicsmod;

import com.runelitegraphicsmod.GraphicsModConfig.RoofEasing;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Iterator;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Scene;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;

final class RoofOpening
{
	enum RevealOwner { NONE, DESTINATION, HOVER, ENTRY, PROXIMITY }

	private static final int TILE = Perspective.LOCAL_TILE_SIZE;
	// Allow one game tick of movement plus time for the next rendered tile.
	static final long HANDOFF_GRACE_NANOS = 650_000_000L;
	// RuneLite tags copies of a roof group on higher planes in the top four bits.
	private static final int ROOF_PLANE_SHIFT = 28;
	private static final int ROOF_GROUP_MASK = (1 << ROOF_PLANE_SHIFT) - 1;

	static final class Opening
	{
		float progress;
		float coverage;
		boolean fullyRevealed, returning;
		boolean entryActive, hoverActive, wasEntryActive, wasHoverActive;
		boolean destinationActive, proximityActive;
		RevealOwner owner = RevealOwner.NONE;
		boolean returnIndependently;
		boolean cameraReveal;
		boolean entryPending, hoverPending;
		long entryDeadline, hoverDeadline;
		long handoffDeadline;
		boolean handoffUntilMovement;
		boolean hoverDestinationHandoff;
		LocalPoint lastDestination;
		boolean playerControlled;
		Set<Integer> ids = java.util.Collections.emptySet();

		void revealImmediately()
		{
			progress = 1f;
			fullyRevealed = true;
			returning = false;
		}

		void beginHandoff(long now, boolean untilMovement)
		{
			handoffDeadline = now + HANDOFF_GRACE_NANOS;
			handoffUntilMovement = untilMovement;
		}

		boolean isFullyHidden()
		{
			return ditherCoverage() >= 1f;
		}

		float ditherCoverage()
		{
			return coverage;
		}

		boolean participatesInSharedReturn()
		{
			return !cameraReveal && !proximityActive && !entryActive && !destinationActive
				&& handoffDeadline == 0 && !hoverDestinationHandoff && !returnIndependently;
		}
	}

	final Map<Integer, Opening> byRoof = new HashMap<>();
	private final Map<Integer, Opening> buildings = new HashMap<>();
	private Scene graphScene;
	private int[][][] graphRoofs;
	private final Map<Integer, Set<Integer>> roofLinks = new HashMap<>();
	private final Map<Integer, Integer> roofPlanes = new HashMap<>();
	private final Map<Integer, RoofGroup> roofGroups = new HashMap<>();
	private final Set<Integer> active = new HashSet<>();
	private final Set<Integer> hoveredGroups = new HashSet<>();
	private final Map<Integer, Long> hoverStarted = new HashMap<>();
	private int[][][] proximityRoofs;
	private final Set<Integer> proximityTargets = new HashSet<>();
	private final Map<Integer, RoofGroup> proximityGroups = new HashMap<>();
	private int proximityX, proximityZ, proximityPlane, proximityDistance;
	private Scene previousScene;
	private final RoofDestination roofDestination = new RoofDestination();
	private long lastFrame;
	private long lastPlayerFrame;
	private int lastPlayerX, lastPlayerZ, lastPlayerPlane;
	private boolean suspended;
	private boolean cameraOnlyLastFrame;

	boolean isSuspended()
	{
		return suspended;
	}

	void sceneLoading()
	{
		lastPlayerFrame = 0;
		roofDestination.clear();
	}

	LocalPoint sampledDestination()
	{
		return roofDestination.get();
	}

	String describeReveals()
	{
		Map<Integer, String> reveals = new TreeMap<>();
		for (Map.Entry<Integer, Opening> entry : byRoof.entrySet())
		{
			Opening building = entry.getValue();
			String reason = building.proximityActive ? "proximity" : building.entryActive ? "entry"
				: building.hoverActive ? (building.cameraReveal ? "camera" : "hover")
				: building.destinationActive ? "destination" : building.returning ? "returning" : "waiting";
			reveals.put(entry.getKey(), reason + (building.isFullyHidden() ? "/hidden" : ""));
		}
		return reveals.toString();
	}

	static String describeRoofColumn(int[][][] roofs, LocalPoint point)
	{
		if (roofs == null || point == null) return "none";
		int[] ids = new int[roofs.length];
		for (int plane = 0; plane < ids.length; plane++)
		{
			ids[plane] = roofIdAt(roofs, plane, point.getSceneX(), point.getSceneY());
		}
		return java.util.Arrays.toString(ids);
	}

	void update(Scene scene, int plane, Player player, boolean suspendReveals, boolean cameraOnly, int proximityDistance,
		 LocalPoint hoveredPoint, int hoveredObjectRoof, Set<Integer> hoveredRoofs, Supplier<LocalPoint> readDestination,
		int entryDelayMillis, int hoverDelayMillis,
		RoofMesh.Index roofIndex, int cameraProbeRadius, float cameraX, float cameraZ, float cameraY,
		float playerHeight, int minimumHoverMillis,
		boolean synchronizedReturn, int wholeRoofFadeMillis, RoofEasing easing)
	{
		long now = System.nanoTime();
		double elapsedMillis = lastFrame == 0 ? 0 : (now - lastFrame) * 1e-6;
		lastFrame = now;
		if (player == null || player.getWorldView().getId() != scene.getWorldViewId())
		{
			// A loading frame may not have a player; retain the old scene state
			// until the next scene can be matched to it.
			byRoof.clear();
			return;
		}
		if (prepareScene(scene))
		{
			elapsedMillis = 0;
		}

		int[][][] roofs = scene.getRoofs();
		LocalPoint location = player.getLocalLocation();
		if (roofs == null || location == null || plane < 0 || plane >= roofs.length)
		{
			byRoof.clear();
			return;
		}
		// Use absolute coordinates so crossing a scene load line does not look like a jump.
		int playerX = scene.getBaseX() * TILE + location.getX();
		int playerZ = scene.getBaseY() * TILE + location.getY();
		boolean initialPlayerFrame = lastPlayerFrame == 0;
		boolean tileChanged = !initialPlayerFrame && (Math.floorDiv(playerX, TILE) != Math.floorDiv(lastPlayerX, TILE)
			|| Math.floorDiv(playerZ, TILE) != Math.floorDiv(lastPlayerZ, TILE) || plane != lastPlayerPlane);
		int previousSceneX = Math.floorDiv(lastPlayerX, TILE) - scene.getBaseX();
		int previousSceneZ = Math.floorDiv(lastPlayerZ, TILE) - scene.getBaseY();
		boolean teleported = !initialPlayerFrame && isTeleport(playerX - lastPlayerX, playerZ - lastPlayerZ,
			plane != lastPlayerPlane, (now - lastPlayerFrame) * 1e-6);
		lastPlayerFrame = now;
		lastPlayerX = playerX;
		lastPlayerZ = playerZ;
		lastPlayerPlane = plane;
		if (suspendReveals)
		{
			if (!suspended) clearRevealState();
			suspended = true;
			byRoof.clear();
			return;
		}
		suspended = false;
		if (cameraOnly && !cameraOnlyLastFrame) clearNonCameraReveals();
		cameraOnlyLastFrame = cameraOnly;
		if (graphScene != scene) buildRoofLinks(scene);

		float fadeStep = (float) (elapsedMillis / wholeRoofFadeMillis);
		if (!cameraOnly && proximityDistance > 0)
		{
			updateProximityTargets(roofs, plane, location.getSceneX(), location.getSceneY(), proximityDistance,
				teleported || initialPlayerFrame);
		}
		else if (proximityRoofs != null)
		{
			clearProximity();
		}
		active.clear();
		for (Opening opening : buildings.values())
		{
			opening.destinationActive = false;
			opening.returnIndependently &= synchronizedReturn;
			opening.wasEntryActive = opening.entryActive;
			opening.wasHoverActive = opening.hoverActive;
			opening.entryActive = false;
			opening.hoverActive = false;
		}
		LocalPoint destination = roofDestination.update(tileChanged, location, cameraOnly ? null : readDestination);
		if (destination != null && destination.getWorldView() == scene.getWorldViewId())
		{
			activateDestination(roofs, plane, destination);
		}
		RoofGroup entryGroup = cameraOnly || proximityDistance > 0 ? null : roofGroupAt(roofs, plane, location);
		int entryKey = activate(entryGroup, true);
		if (teleported && entryKey > 0)
		{
			buildings.get(entryKey).revealImmediately();
		}
		hoveredGroups.clear();
		if (hoveredObjectRoof > 0)
		{
			hoverGroup(roofGroup(hoveredObjectRoof), now, minimumHoverMillis);
		}
		for (int roofId : hoveredRoofs)
		{
			RoofGroup group = roofGroup(roofId);
			hoverGroup(group, now, minimumHoverMillis);
		}
		if (hoveredPoint != null)
		{
			hoverGroup(roofGroupAt(roofs, plane, hoveredPoint), now, minimumHoverMillis);
		}
		hoverStarted.keySet().retainAll(hoveredGroups);
		// Keep an entry reveal active across stairs even when the current
		// plane has no directly assigned group at the player's tile.
		for (Map.Entry<Integer, Opening> entry : buildings.entrySet())
		{
			Opening opening = entry.getValue();
			if (!opening.entryActive && opening.playerControlled && containsRoofAt(roofs, location, opening.ids))
			{
				opening.entryActive = true;
				opening.cameraReveal = false;
				active.add(entry.getKey());
			}
		}
		if (synchronizedReturn) releaseReturnsOnEntry(buildings.values());
		int playerPlane = player.getWorldView().getPlane();
		int floorRoof = roofIdAt(roofs, playerPlane - 1, location.getSceneX(), location.getSceneY());
		WorldPoint serverPosition = cameraOnly ? player.getWorldLocation() : null;
		int landingRoof = serverPosition != null && serverPosition.getPlane() > playerPlane
			? roofIdAt(roofs, serverPosition.getPlane() - 1, serverPosition.getX() - scene.getBaseX(), serverPosition.getY() - scene.getBaseY()) : 0;
		if (roofIndex != null)
		{
			Set<Integer> hits = roofIndex.trace(cameraProbeRadius,
				cameraX, cameraY, cameraZ, location.getX(), playerHeight, location.getY());
			for (int roofId : cameraRoofLayers(hits, playerPlane, floorRoof, landingRoof))
			{
				active.add(~roofId);
				Opening opening = buildings.computeIfAbsent(~roofId, ignored -> new Opening());
				if (!opening.cameraReveal) opening.ids = java.util.Collections.singleton(roofId);
				opening.cameraReveal = true;
				opening.hoverActive = true;
				opening.returnIndependently = true;
			}
		}
		updateHoverDestinationHandoffs(roofs, plane, location, tileChanged, destination,
			cameraOnly ? null : readDestination, now, previousSceneX, previousSceneZ);
		boolean otherHoverActive = synchronizedReturn && hasActiveHover(buildings.values());
		if (otherHoverActive)
		{
			long elapsedNanos = (long) (elapsedMillis * 1_000_000.0);
			pauseReturnDeadlines(buildings.values(), now - elapsedNanos, elapsedNanos);
		}
		byRoof.clear();
		advanceReveals(now, fadeStep, entryDelayMillis, hoverDelayMillis, easing,
			synchronizedReturn, playerPlane, floorRoof, landingRoof);
		if (synchronizedReturn) startSynchronizedReturns(buildings.values(), hasActiveHover(buildings.values()), now);
	}

	void updateHoverDestinationHandoffs(int[][][] roofs, int plane, LocalPoint player, boolean tileChanged,
		LocalPoint sampledDestination, Supplier<LocalPoint> readDestination, long now, int previousX, int previousZ)
	{
		if (tileChanged || readDestination == null)
		{
			for (Opening opening : buildings.values())
			{
				if (tileChanged && opening.handoffUntilMovement)
				{
					if (sampledDestination != null && sampledDestination.getWorldView() == player.getWorldView()
						&& movingToward(opening.lastDestination, player, previousX, previousZ))
					{
						opening.beginHandoff(now, true);
					}
					else
					{
						opening.handoffDeadline = Math.min(opening.handoffDeadline, now);
					}
				}
				if (tileChanged && opening.hoverDestinationHandoff)
				{
					opening.beginHandoff(now, true);
				}
				opening.hoverDestinationHandoff = false;
			}
			return;
		}

		Set<Integer> destinationGroups = null;
		for (Map.Entry<Integer, Opening> entry : buildings.entrySet())
		{
			Opening opening = entry.getValue();
			if (opening.cameraReveal || opening.hoverActive || opening.proximityActive || opening.entryActive
				|| opening.destinationActive || opening.returning || opening.progress <= 0f
				|| opening.handoffDeadline != 0
				|| (!opening.hoverDestinationHandoff && opening.owner != RevealOwner.HOVER
					&& !opening.hoverPending && opening.hoverDeadline <= now))
			{
				continue;
			}
			if (destinationGroups == null)
			{
				// Preview a possible handoff without activating destination reveals before movement.
				LocalPoint pending = readDestination.get();
				destinationGroups = new HashSet<>();
				if (pending != null && !pending.equals(sampledDestination) && pending.getWorldView() == player.getWorldView()
					&& (pending.getSceneX() != player.getSceneX() || pending.getSceneY() != player.getSceneY()))
				{
					for (int level = plane; level < roofs.length - 1; level++)
					{
						RoofGroup group = roofGroupAt(roofs, level, pending);
						if (group != null) destinationGroups.add(group.key);
					}
				}
			}
			boolean matches = destinationGroups.contains(entry.getKey());
			if (!matches && opening.hoverDestinationHandoff)
			{
				opening.beginHandoff(now, true);
			}
			opening.hoverDestinationHandoff = matches;
		}
	}

	private static boolean movingToward(LocalPoint target, LocalPoint player, int previousX, int previousZ)
	{
		if (target == null || target.getWorldView() != player.getWorldView()) return false;
		long oldX = previousX - target.getSceneX();
		long oldZ = previousZ - target.getSceneY();
		long newX = player.getSceneX() - target.getSceneX();
		long newZ = player.getSceneY() - target.getSceneY();
		return newX * newX + newZ * newZ < oldX * oldX + oldZ * oldZ;
	}

	void activateDestination(int[][][] roofs, int plane, LocalPoint destination)
	{
		for (int level = plane; level < roofs.length - 1; level++)
		{
			RoofGroup group = roofGroupAt(roofs, level, destination);
			if (group == null) continue;
			Opening opening = buildings.computeIfAbsent(group.key, ignored -> new Opening());
			if (opening.destinationActive) continue;
			opening.ids = group.ids;
			opening.lastDestination = destination;
			opening.destinationActive = true;
			for (int id : group.ids)
			{
				Opening camera = buildings.get(~id);
				if (camera != null) camera.destinationActive = true;
			}
		}
	}

	void advanceReveals(long now, float fadeStep, int entryDelayMillis, int hoverDelayMillis,
		RoofEasing easing, boolean synchronizedReturn, int playerPlane, int floorRoof, int landingRoof)
	{
		for (Iterator<Map.Entry<Integer, Opening>> it = buildings.entrySet().iterator(); it.hasNext(); )
		{
			Map.Entry<Integer, Opening> entry = it.next();
			Opening opening = entry.getValue();
			if (opening.cameraReveal && !cameraRoofAllowed(~entry.getKey(), playerPlane, floorRoof, landingRoof))
			{
				it.remove();
				continue;
			}
			if (!opening.entryActive && opening.wasEntryActive && opening.playerControlled)
			{
				opening.playerControlled = false;
			}
			boolean buildingActive = active.contains(entry.getKey());
			if (!advanceBuilding(opening, buildingActive, now,
				fadeStep, entryDelayMillis, hoverDelayMillis, !synchronizedReturn || opening.returnIndependently))
			{
				it.remove();
				continue;
			}
			opening.coverage = easing.apply(opening.progress);
			for (int id : opening.ids) publish(id, opening);
		}
	}

	private void publish(int id, Opening opening)
	{
		Opening current = byRoof.get(id);
		if (current == null || opening.coverage > current.coverage) byRoof.put(id, opening);
	}

	static boolean isTeleport(int deltaX, int deltaZ, boolean planeChanged, double elapsedMillis)
	{
		// Running covers up to two tiles per game tick. Allow for client-tick movement and skipped frames.
		double runDistance = 2.0 * TILE * elapsedMillis / 600.0;
		double movementLimit = Math.max(TILE * 0.5, runDistance + TILE * 0.25);
		return planeChanged || Math.max(Math.abs(deltaX), Math.abs(deltaZ)) > movementLimit;
	}

	void updateProximityTargets(int[][][] roofs, int plane, int sceneX, int sceneZ, int distance, boolean immediate)
	{
		if (roofs != graphRoofs) buildRoofLinks(roofs);
		if (immediate)
		{
			buildings.values().removeIf(opening -> opening.owner == RevealOwner.PROXIMITY
				&& !opening.hoverActive && !opening.destinationActive);
			clearProximity();
		}
		if (roofs != proximityRoofs || plane != proximityPlane || sceneX != proximityX
			|| sceneZ != proximityZ || distance != proximityDistance)
		{
			findProximityTargets(roofs, plane, sceneX, sceneZ, distance);
		}
		for (Opening opening : buildings.values()) opening.proximityActive = false;
		for (RoofGroup group : proximityGroups.values())
		{
			Opening opening = buildings.computeIfAbsent(group.key, ignored -> new Opening());
			opening.ids = group.ids;
			opening.proximityActive = true;
			if (immediate) opening.revealImmediately();
		}
	}

	private void findProximityTargets(int[][][] roofs, int plane, int sceneX, int sceneZ, int distance)
	{
		proximityRoofs = roofs;
		proximityPlane = plane;
		proximityX = sceneX;
		proximityZ = sceneZ;
		proximityDistance = distance;
		proximityTargets.clear();
		proximityGroups.clear();
		// Roof IDs on a plane describe geometry above that plane. Leave floors below the player visible.
		for (int level = plane; level < roofs.length - 1; level++)
		{
			for (int dx = -distance; dx <= distance; dx++)
			{
				for (int dz = -distance; dz <= distance; dz++)
				{
					if (dx * dx + dz * dz > distance * distance) continue;
					int id = roofIdAt(roofs, level, sceneX + dx, sceneZ + dz);
					if (id > 0 && !proximityTargets.contains(id))
					{
						RoofGroup group = roofGroup(id);
						proximityTargets.addAll(group.ids);
						proximityGroups.put(group.key, group);
					}
				}
			}
		}
	}

	static boolean isStandingOnRoof(int[][][] roofs, int plane, int sceneX, int sceneZ)
	{
		if (roofs == null || plane <= 0 || plane >= roofs.length) return false;
		int floor = roofIdAt(roofs, plane - 1, sceneX, sceneZ);
		if (floor <= 0) return false;

		int overhead = roofIdAt(roofs, plane, sceneX, sceneZ);
		// A copy of the roof underfoot does not indicate a separate ceiling above the player.
		return overhead == 0 || isInheritedRoof(overhead, floor);
	}

	private static boolean isInheritedRoof(int roof, int below)
	{
		return below > 0 && (roof & ROOF_GROUP_MASK) == (below & ROOF_GROUP_MASK)
			&& (roof >>> ROOF_PLANE_SHIFT) == (below >>> ROOF_PLANE_SHIFT) + 1;
	}

	Set<Integer> cameraRoofLayers(Collection<Integer> hits, int plane, int floorRoof, int landingRoof)
	{
		if (hits.isEmpty()) return java.util.Collections.emptySet();
		Set<Integer> layers = new HashSet<>();
		ArrayDeque<Integer> pending = new ArrayDeque<>(hits);
		while (!pending.isEmpty())
		{
			int roof = pending.removeFirst();
			if (!cameraRoofAllowed(roof, plane, floorRoof, landingRoof) || !layers.add(roof)) continue;
			Set<Integer> links = roofLinks.get(roof);
			if (links != null) pending.addAll(links);
		}
		return layers;
	}

	private boolean cameraRoofAllowed(int roof, int plane, int floorRoof, int landingRoof)
	{
		int base = roof & ROOF_GROUP_MASK;
		return roofPlanes.getOrDefault(roof, -1) >= plane
			&& base != (floorRoof & ROOF_GROUP_MASK) && base != (landingRoof & ROOF_GROUP_MASK);
	}

	static float traceWidth(int radius, float remaining)
	{
		return radius * Math.min(1f, remaining / TILE);
	}

	boolean prepareScene(Scene scene)
	{
		if (scene == previousScene) return false;
		remapScene(previousScene, scene);
		previousScene = scene;
		return true;
	}

	void holdDuringLoad(Scene scene, long now, boolean cameraOnly)
	{
		prepareScene(scene);
		if (cameraOnly)
		{
			clearNonCameraReveals();
			byRoof.clear();
			for (Opening opening : buildings.values())
			{
				for (int id : opening.ids) publish(id, opening);
			}
		}
		lastFrame = now;
		lastPlayerFrame = 0;
	}

	private void remapScene(Scene previous, Scene next)
	{
		if (previous == null || previous.isInstance() || next.isInstance())
		{
			byRoof.clear();
			clearRevealState();
			return;
		}
		remapRoofs(previous.getRoofs(), next.getRoofs(), previous.getBaseX() - next.getBaseX(), previous.getBaseY() - next.getBaseY());
		graphScene = next;
	}

	void remapRoofs(int[][][] previous, int[][][] next, int shiftX, int shiftZ)
	{
		byRoof.clear();
		Set<Integer> wanted = new HashSet<>();
		for (Opening opening : buildings.values()) wanted.addAll(opening.ids);
		Map<Integer, Set<Integer>> mapping = mapRoofIds(previous, next, shiftX, shiftZ, wanted);
		if (next != null) buildRoofLinks(next);
		if (mapping.isEmpty())
		{
			clearRevealState();
			return;
		}
		clearProximity();
		Map<Integer, Opening> remapped = new HashMap<>();
		for (Opening old : buildings.values())
		{
			Set<Integer> mapped = mappedIds(old.ids, mapping);
			while (!mapped.isEmpty())
			{
				int first = mapped.iterator().next();
				Opening copy = copyOpening(old);
				RoofGroup group = old.cameraReveal ? null : roofGroup(first);
				copy.ids = group == null ? java.util.Collections.singleton(first) : group.ids;
				mapped.removeAll(copy.ids);
				int key = group == null ? ~first : group.key;
				Opening existing = remapped.get(key);
				if (existing == null || copy.progress > existing.progress) remapped.put(key, copy);
			}
		}
		buildings.clear();
		buildings.putAll(remapped);
		for (Opening opening : buildings.values())
		{
			for (int id : opening.ids) publish(id, opening);
		}
	}

	void reset()
	{
		clearRevealState();
		byRoof.clear();
		previousScene = null;
		lastFrame = 0;
		lastPlayerFrame = 0;
		suspended = false;
		cameraOnlyLastFrame = false;
	}

	private void clearRevealState()
	{
		buildings.clear();
		roofDestination.clear();
		clearNonCameraReveals();
	}

	private void clearNonCameraReveals()
	{
		buildings.values().removeIf(opening -> !opening.cameraReveal);
		hoverStarted.clear();
		hoveredGroups.clear();
		clearProximity();
	}

	private void clearProximity()
	{
		proximityRoofs = null;
		proximityTargets.clear();
		proximityGroups.clear();
		for (Opening opening : buildings.values()) opening.proximityActive = false;
	}

	private static Set<Integer> mappedIds(Set<Integer> oldIds, Map<Integer, Set<Integer>> mapping)
	{
		Set<Integer> result = new HashSet<>();
		for (int id : oldIds)
		{
			Set<Integer> newIds = mapping.get(id);
			if (newIds != null) result.addAll(newIds);
		}
		return result;
	}

	static Map<Integer, Set<Integer>> mapRoofIds(int[][][] oldRoofs, int[][][] newRoofs,
		int shiftX, int shiftZ, Set<Integer> wanted)
	{
		Map<Integer, Set<Integer>> mapping = new HashMap<>();
		if (oldRoofs == null || newRoofs == null || wanted.isEmpty()) return mapping;
		for (int plane = 0; plane < Math.min(oldRoofs.length, newRoofs.length); plane++)
		{
			int[][] oldPlane = oldRoofs[plane], newPlane = newRoofs[plane];
			for (int x = Math.max(0, -shiftX); x < oldPlane.length && x + shiftX < newPlane.length; x++)
			{
				int nx = x + shiftX;
				for (int z = Math.max(0, -shiftZ); z < oldPlane[x].length && z + shiftZ < newPlane[nx].length; z++)
				{
					int oldId = oldPlane[x][z], newId = newPlane[nx][z + shiftZ];
					if (newId > 0 && wanted.contains(oldId))
						mapping.computeIfAbsent(oldId, k -> new HashSet<>()).add(newId);
				}
			}
		}
		return mapping;
	}

	static Opening copyOpening(Opening old)
	{
		Opening copy = new Opening();
		copy.progress = old.progress;
		copy.coverage = old.coverage;
		copy.fullyRevealed = old.fullyRevealed; copy.returning = old.returning;
		copy.owner = old.owner;
		copy.destinationActive = old.destinationActive;
		copy.entryActive = old.entryActive; copy.hoverActive = old.hoverActive;
		copy.wasEntryActive = old.wasEntryActive; copy.wasHoverActive = old.wasHoverActive;
		copy.entryPending = old.entryPending; copy.hoverPending = old.hoverPending;
		copy.entryDeadline = old.entryDeadline; copy.hoverDeadline = old.hoverDeadline;
		copy.handoffDeadline = old.handoffDeadline;
		copy.handoffUntilMovement = old.handoffUntilMovement;
		copy.hoverDestinationHandoff = old.hoverDestinationHandoff;
		copy.playerControlled = old.playerControlled;
		copy.returnIndependently = old.returnIndependently;
		copy.cameraReveal = old.cameraReveal;
		return copy;
	}

	// Both triggers have independent deadlines. A release during expansion is
	// deferred until expansion finishes, so a short hover still reveals fully.
	static boolean advanceBuilding(Opening opening, boolean active, long now, float step,
		int entryDelayMillis, int hoverDelayMillis)
	{
		return advanceBuilding(opening, active, now, step, entryDelayMillis, hoverDelayMillis, true);
	}

	static boolean advanceBuilding(Opening opening, boolean active, long now, float step,
		int entryDelayMillis, int hoverDelayMillis, boolean allowStartReturn)
	{
		RevealOwner previousOwner = opening.owner;
		opening.owner = opening.proximityActive ? RevealOwner.PROXIMITY
			: opening.entryActive ? RevealOwner.ENTRY
			: opening.hoverActive ? RevealOwner.HOVER
			: opening.destinationActive ? RevealOwner.DESTINATION : RevealOwner.NONE;
		boolean heldOpen = active || opening.owner != RevealOwner.NONE;
		if (opening.proximityActive)
		{
			opening.hoverPending = false;
			opening.hoverDeadline = 0;
		}
		if (heldOpen)
		{
			opening.handoffDeadline = 0;
			opening.handoffUntilMovement = false;
			opening.hoverDestinationHandoff = false;
		}
		else if (previousOwner == RevealOwner.PROXIMITY)
		{
			if (opening.progress == 0f) return false;
			opening.fullyRevealed = false;
			opening.returning = true;
		}
		else if (previousOwner == RevealOwner.DESTINATION)
		{
			if (opening.progress == 0f) return false;
			opening.beginHandoff(now, true);
		}
		if (opening.entryActive) { opening.entryPending = false; opening.entryDeadline = 0; }
		if (opening.hoverActive) { opening.hoverPending = false; opening.hoverDeadline = 0; }
		if (opening.wasEntryActive && !opening.entryActive)
		{
			if (!opening.fullyRevealed && !opening.returning) opening.entryPending = true;
			else opening.entryDeadline = now + entryDelayMillis * 1_000_000L;
		}
		if (opening.wasHoverActive && !opening.hoverActive && !opening.proximityActive
			&& previousOwner != RevealOwner.PROXIMITY)
		{
			if (!opening.fullyRevealed && !opening.returning) opening.hoverPending = true;
			else opening.hoverDeadline = now + hoverDelayMillis * 1_000_000L;
		}
		if (opening.hoverDestinationHandoff) return true;
		if (opening.handoffDeadline != 0)
		{
			if (now < opening.handoffDeadline) return true;
			opening.handoffDeadline = 0;
			opening.handoffUntilMovement = false;
			if (!opening.hoverPending && now >= opening.hoverDeadline)
			{
				opening.fullyRevealed = false;
				opening.returning = true;
			}
		}
		if (heldOpen && opening.returning)
		{
			opening.returning = false;
			opening.fullyRevealed = false;
		}
		boolean completedThisFrame = false;
		if (!opening.fullyRevealed && !opening.returning)
		{
			opening.progress = Math.min(1f, opening.progress + step);
			if (opening.progress >= 1f)
			{
				opening.fullyRevealed = true;
				completedThisFrame = true;
				if (opening.entryPending) opening.entryDeadline = now + entryDelayMillis * 1_000_000L;
				if (opening.hoverPending) opening.hoverDeadline = now + hoverDelayMillis * 1_000_000L;
				opening.entryPending = opening.hoverPending = false;
			}
		}
		if (allowStartReturn && opening.fullyRevealed && !completedThisFrame && !heldOpen && now >= opening.entryDeadline && now >= opening.hoverDeadline)
		{
			opening.fullyRevealed = false;
			opening.returning = true;
		}
		if (opening.returning)
		{
			opening.progress = Math.max(0f, opening.progress - step);
			return opening.progress > 0f;
		}
		return true;
	}

	static void releaseReturnsOnEntry(Collection<Opening> openings)
	{
		boolean justEntered = false;
		for (Opening opening : openings)
		{
			if (opening.entryActive && !opening.wasEntryActive)
			{
				justEntered = true;
				break;
			}
		}
		// Release roofs already waiting when entering. Hovering any of them again rejoins the group.
		for (Opening opening : openings)
		{
			if (opening.cameraReveal) continue;
			if (opening.entryActive || opening.hoverActive) opening.returnIndependently = false;
			else if (justEntered && !opening.destinationActive) opening.returnIndependently = true;
		}
	}

	static boolean hasActiveHover(Collection<Opening> openings)
	{
		for (Opening opening : openings)
			if (opening.hoverActive && opening.participatesInSharedReturn()) return true;
		return false;
	}

	static void pauseReturnDeadlines(Collection<Opening> openings, long frameStart, long elapsedNanos)
	{
		if (elapsedNanos <= 0) return;
		for (Opening opening : openings)
		{
			if (!opening.participatesInSharedReturn()) continue;
			if (opening.entryDeadline > 0 && opening.entryDeadline > frameStart) opening.entryDeadline += elapsedNanos;
			if (opening.hoverDeadline > 0 && opening.hoverDeadline > frameStart) opening.hoverDeadline += elapsedNanos;
		}
	}

	private static boolean hasExpandingBuilding(Collection<Opening> openings)
	{
		for (Opening opening : openings)
			if (opening.participatesInSharedReturn() && !opening.fullyRevealed && !opening.returning) return true;
		return false;
	}

	static boolean startSynchronizedReturns(Collection<Opening> openings, boolean anyActive, long now)
	{
		if (anyActive || hasExpandingBuilding(openings)) return false;
		for (Opening opening : openings)
			if (opening.participatesInSharedReturn() && (now < opening.entryDeadline || now < opening.hoverDeadline)) return false;
		boolean started = false;
		for (Opening opening : openings)
		{
			if (opening.participatesInSharedReturn() && opening.fullyRevealed)
			{
				opening.fullyRevealed = false;
				opening.returning = true;
				started = true;
			}
		}
		return started;
	}

	private boolean containsRoofAt(int[][][] roofs, LocalPoint point, Set<Integer> ids)
	{
		int x = point.getSceneX() + GraphicsModPlugin.SCENE_OFFSET;
		int z = point.getSceneY() + GraphicsModPlugin.SCENE_OFFSET;
		for (int[][] level : roofs)
		{
			if (x >= 0 && x < level.length && z >= 0 && z < level[x].length && ids.contains(level[x][z]))
				return true;
		}
		return false;
	}

	private void hoverGroup(RoofGroup group, long now, int delayMillis)
	{
		if (group == null || !hoveredGroups.add(group.key)) return;
		long started = hoverStarted.computeIfAbsent(group.key, ignored -> now);
		Opening opening = buildings.get(group.key);
		if (now - started >= delayMillis * 1_000_000L || opening != null
			&& (opening.proximityActive || opening.owner == RevealOwner.PROXIMITY))
		{
			activate(group, false);
		}
	}

	private int activate(RoofGroup group, boolean player)
	{
		if (group == null) return 0;
		int key = group.key;
		Opening opening = buildings.get(key);
		boolean newOpening = opening == null;
		if (newOpening)
		{
			opening = new Opening();
			buildings.put(key, opening);
		}
		opening.ids = group.ids;
		opening.cameraReveal = false;
		if (player || newOpening) opening.playerControlled = player;
		if (player) opening.entryActive = true;
		else opening.hoverActive = true;
		active.add(key);
		return key;
	}

	void invalidateRoofLinks(Scene scene)
	{
		if (graphScene == scene)
		{
			graphScene = null;
			graphRoofs = null;
		}
	}

	private void buildRoofLinks(Scene scene)
	{
		graphScene = scene;
		buildRoofLinks(scene.getRoofs());
	}

	void buildRoofLinks(int[][][] roofs)
	{
		graphRoofs = roofs;
		if (roofs == proximityRoofs) proximityDistance = -1;
		roofLinks.clear();
		roofGroups.clear();
		roofPlanes.clear();
		for (int plane = 0; plane < roofs.length - 1; plane++)
		{
			int[][] lower = roofs[plane];
			linkEnclosedGroups(lower, roofLinks);
			for (int[] row : lower)
			{
				for (int id : row)
				{
					if (id > 0) roofPlanes.putIfAbsent(id, plane);
				}
			}
			int[][] upper = plane + 1 < roofs.length - 1 ? roofs[plane + 1] : lower;
			for (int x = 0; x < Math.min(lower.length, upper.length); x++)
			{
				for (int z = 0; z < Math.min(lower[x].length, upper[x].length); z++)
				{
					int a = lower[x][z], b = upper[x][z];
					if (a > 0 && b > 0 && a != b)
					{
						roofLinks.computeIfAbsent(a, k -> new HashSet<>()).add(b);
						roofLinks.computeIfAbsent(b, k -> new HashSet<>()).add(a);
					}
				}
			}
		}
	}

	// A roof group entirely surrounded by one other group is an interior
	// section of that group. Touching groups with any open boundary are left
	// independent to avoid joining neighboring buildings.
	static void linkEnclosedGroups(int[][] roofs, Map<Integer, Set<Integer>> links)
	{
		Map<Integer, Integer> boundary = new HashMap<>();
		for (int x = 0; x < roofs.length; x++)
		{
			for (int z = 0; z < roofs[x].length; z++)
			{
				int id = roofs[x][z];
				if (id <= 0) continue;
				addBoundary(boundary, id, x > 0 && z < roofs[x - 1].length ? roofs[x - 1][z] : 0);
				addBoundary(boundary, id, x + 1 < roofs.length && z < roofs[x + 1].length ? roofs[x + 1][z] : 0);
				addBoundary(boundary, id, z > 0 ? roofs[x][z - 1] : 0);
				addBoundary(boundary, id, z + 1 < roofs[x].length ? roofs[x][z + 1] : 0);
			}
		}
		for (Map.Entry<Integer, Integer> entry : boundary.entrySet())
		{
			int enclosed = entry.getKey(), surrounding = entry.getValue();
			if (surrounding > 0 && boundary.getOrDefault(surrounding, 0) != enclosed)
			{
				links.computeIfAbsent(enclosed, k -> new HashSet<>()).add(surrounding);
				links.computeIfAbsent(surrounding, k -> new HashSet<>()).add(enclosed);
			}
		}
	}

	private static void addBoundary(Map<Integer, Integer> boundary, int id, int neighbor)
	{
		if (neighbor == id) return;
		Integer previous = boundary.get(id);
		if (previous == null) boundary.put(id, neighbor > 0 ? neighbor : -1);
		else if (previous != neighbor) boundary.put(id, -1);
	}

	// Match Perspective.localToCanvasGpu: client X/Y are horizontal and Z is height.
	static float[] mouseDirection(Client client)
	{
		Point mouse = client.getMouseCanvasPosition();
		if (mouse == null || client.getScale() <= 0) return null;
		int mx = mouse.getX() - client.getViewportXOffset();
		int my = mouse.getY() - client.getViewportYOffset();
		if (mx < 0 || my < 0 || mx >= client.getViewportWidth() || my >= client.getViewportHeight()) return null;
		float right = (mx - client.getViewportWidth() * 0.5f) / client.getScale();
		float down = (my - client.getViewportHeight() * 0.5f) / client.getScale();
		return mouseRay(right, down, client.getCameraFpPitch(), client.getCameraFpYaw());
	}

	static LocalPoint mouseGround(Client client, int plane, LocalPoint player, float[] ray)
	{
		float rx = ray[0], ry = ray[1], rz = ray[2];
		if (ry <= 0.00001f) return null;
		float cx = client.getCameraFpX(), cz = client.getCameraFpY(), cy = client.getCameraFpZ();
		int height = Perspective.getTileHeight(client, player, plane);
		LocalPoint point = null;
		for (int i = 0; i < 5; i++)
		{
			float t = (height - cy) / ry;
			if (t <= 0 || t > 50000) return null;
			point = new LocalPoint((int) (cx + rx * t), (int) (cz + rz * t), client.getTopLevelWorldView());
			int x = point.getSceneX(), y = point.getSceneY();
			if (x < 0 || y < 0 || x >= Constants.SCENE_SIZE || y >= Constants.SCENE_SIZE) return null;
			if (i < 4)
			{
				int nextHeight = Perspective.getTileHeight(client, point, plane);
				if (nextHeight == height) return point;
				height = nextHeight;
			}
		}
		return point;
	}

	static float[] mouseRoofRay(Client client, LocalPoint player, int drawDistance, float[] ray)
	{
		float length = (float) Math.sqrt(ray[0] * ray[0] + ray[1] * ray[1] + ray[2] * ray[2]);
		float cameraDistance = (float) Math.hypot(client.getCameraFpX() - player.getX(), client.getCameraFpY() - player.getY());
		float maxDistance = drawDistance * TILE + cameraDistance;
		return new float[]{client.getCameraFpX() + ray[0] / length * maxDistance,
			client.getCameraFpZ() + ray[1] / length * maxDistance,
			client.getCameraFpY() + ray[2] / length * maxDistance};
	}

	static float[] mouseRay(float right, float down, float pitch, float yaw)
	{
		float sp = (float) Math.sin(pitch), cp = (float) Math.cos(pitch);
		float sy = (float) Math.sin(yaw), cy = (float) Math.cos(yaw);
		float forward = cp - down * sp;
		return new float[]{right * cy - forward * sy, down * cp + sp, right * sy + forward * cy};
	}

	private RoofGroup roofGroupAt(int[][][] roofs, int plane, LocalPoint point)
	{
		int roof = roofIdAt(roofs, plane, point.getSceneX(), point.getSceneY());
		return roof > 0 ? roofGroup(roof) : null;
	}

	static int objectHoverRoofId(int[][][] roofs, int plane, MenuAction action, int sceneX, int sceneZ)
	{
		return isObjectMenuAction(action) ? roofIdAt(roofs, plane, sceneX, sceneZ) : 0;
	}

	static boolean isObjectMenuAction(MenuAction action)
	{
		switch (action)
		{
			case GAME_OBJECT_FIRST_OPTION:
			case GAME_OBJECT_SECOND_OPTION:
			case GAME_OBJECT_THIRD_OPTION:
			case GAME_OBJECT_FOURTH_OPTION:
			case GAME_OBJECT_FIFTH_OPTION:
			case EXAMINE_OBJECT:
			case ITEM_USE_ON_GAME_OBJECT:
			case WIDGET_TARGET_ON_GAME_OBJECT:
				return true;
			default:
				return false;
		}
	}

	static int objectFootprintRoofId(int[][][] roofs, int plane, int minX, int minZ, int maxX, int maxZ)
	{
		for (int x = minX; x <= maxX; x++)
		{
			for (int z = minZ; z <= maxZ; z++)
			{
				int id = roofIdAt(roofs, plane, x, z);
				if (id > 0) return id;
			}
		}
		return 0;
	}

	static int wallHoverRoofId(int[][][] roofs, int plane, int sceneX, int sceneZ)
	{
		if (roofs == null || plane < 0 || plane >= roofs.length) return 0;
		return SceneUploader.uniqueAdjacentRoof(roofs[plane], sceneX + GraphicsModPlugin.SCENE_OFFSET, sceneZ + GraphicsModPlugin.SCENE_OFFSET);
	}

	private static int roofIdAt(int[][][] roofs, int plane, int sceneX, int sceneZ)
	{
		int x = sceneX + GraphicsModPlugin.SCENE_OFFSET;
		int z = sceneZ + GraphicsModPlugin.SCENE_OFFSET;
		if (roofs == null || plane < 0 || plane >= roofs.length
			|| x < 0 || x >= roofs[plane].length || z < 0 || z >= roofs[plane][x].length) return 0;
		return roofs[plane][x][z];
	}

	private RoofGroup roofGroup(int roof)
	{
		RoofGroup group = roofGroups.get(roof);
		if (group != null) return group;
		Set<Integer> result = new HashSet<>();
		result.add(roof);
		ArrayDeque<Integer> pending = new ArrayDeque<>();
		pending.add(roof);
		while (!pending.isEmpty())
		{
			Set<Integer> links = roofLinks.get(pending.remove());
			if (links == null) continue;
			for (int next : links)
			{
				if (result.add(next)) pending.add(next);
			}
		}
		group = new RoofGroup(java.util.Collections.min(result), result);
		for (int id : result) roofGroups.put(id, group);
		return group;
	}

	private static final class RoofGroup
	{
		final int key;
		final Set<Integer> ids;

		RoofGroup(int key, Set<Integer> ids)
		{
			this.key = key;
			this.ids = ids;
		}
	}
}
