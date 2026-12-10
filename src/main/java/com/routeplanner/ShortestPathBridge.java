package com.routeplanner;

import lombok.RequiredArgsConstructor;
import com.routeplanner.transport.Transport;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.eventbus.*;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.plugins.*;
import javax.inject.*;
import java.util.*;
import java.util.regex.*;

/**
 * Optional bridge to the Shortest Path plugin's cross-plugin API
 * (https://github.com/Skretzo/shortest-path/blob/master/docs/Cross-plugin-communication.md).
 *
 * Plugin Hub plugins can't share classes, so this talks to Shortest Path purely through
 * PluginMessage events. It works in one of two ways, picked by the "Shortest Path draws the
 * route" setting:
 *
 * Querying (setting off): a "query" asks Shortest Path to compute a path without drawing anything,
 * and it answers with a "result" carrying the same id, which Route Planner draws as its own path.
 * When Shortest Path isn't installed/enabled, or stops answering (e.g. an older version without
 * query support), isActive() goes false and the built-in A* is used instead.
 *
 * Hand-off (setting on): the step's destination is given to Shortest Path as its target (a "path"
 * message, the same as its "Set Target" menu option), and Shortest Path finds, draws and keeps up
 * to date the route there itself, with its own teleport, item and transport highlights. When the
 * route no longer needs it the target is cleared again, but only if it is still the one Route
 * Planner set: a "getTarget" asks first, so a target the user set by hand is kept.
 *
 * Shortest Path posts its answers with clientThread.invokeLater, so the handler runs on the client
 * thread like everything else here (called from PathfinderOverlay.onGameTick).
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ShortestPathBridge {

    private static final String NAMESPACE = "shortestpath";
    private static final String PLUGIN_NAME = "Shortest Path";
    private static final String ID_PREFIX = "routeplanner-";
    /** Pathfinder updates (every 2 game ticks) to wait for an answer before giving up. */
    private static final int RESPONSE_TIMEOUT_UPDATES = 4;
    /** Pathfinder updates to wait after a timeout before trying Shortest Path again (~2 min). */
    private static final int RETRY_AFTER_TIMEOUT_UPDATES = 100;

    /** An answer to one of our queries, already converted to plain route-planner types. */
    @RequiredArgsConstructor
    public static final class Result {
        final String id;
        final List<WorldPoint> path;
        final boolean reached;
        final boolean cancelled;
        /** Shortest Path's own description of each jump on the path (stairs, teleports...). */
        final List<Transport> jumps;

    }

    private final EventBus eventBus;
    private final PluginManager pluginManager;
    private final RoutePlannerConfig config;

    private int nextId = 0;

    // Querying
    private String pendingId;
    private WorldPoint pendingTarget;
    private int updatesWaiting;
    private int timeoutCooldown;
    private volatile Result latest;

    // Hand-off
    /** The target Route Planner last gave Shortest Path, or null when it has none of ours. */
    private WorldPoint shown;
    /** Send the target again on the next show(), even if it hasn't changed. */
    private boolean resend;
    /** The getTarget asked before clearing, and the target it is meant to clear. */
    private String releaseId;
    private WorldPoint releasing;

    /**
     * True when the user picked Shortest Path to query, and it's installed, enabled and answering.
     * False in hand-off mode: see {@link #isHandingOff()}.
     */
    public boolean isActive() {
        return config.pathfinder() == PathfinderMode.SHORTEST_PATH
            && !config.shortestPathDraws()
            && timeoutCooldown == 0
            && isShortestPathEnabled();
    }

    /** True when the user picked Shortest Path to draw the route itself, and it's installed and enabled. */
    public boolean isHandingOff() {
        return config.pathfinder() == PathfinderMode.SHORTEST_PATH
            && config.shortestPathDraws()
            && isShortestPathEnabled();
    }

    private boolean isShortestPathEnabled() {
        for (Plugin p : pluginManager.getPlugins()) {
            PluginDescriptor d = p.getClass().getAnnotation(PluginDescriptor.class);
            if (d != null && PLUGIN_NAME.equalsIgnoreCase(d.name())) {
                return pluginManager.isPluginEnabled(p);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ querying

    /**
     * Advance timers once per pathfinder update. Returns true if a pending query just timed out,
     * meaning the caller should rebuild with the built-in pathfinder right away.
     */
    public boolean tick() {
        if (timeoutCooldown > 0) timeoutCooldown--;
        if (pendingId == null) return false;
        if (++updatesWaiting <= RESPONSE_TIMEOUT_UPDATES) return false;
        reset();
        timeoutCooldown = RETRY_AFTER_TIMEOUT_UPDATES;
        return true;
    }

    /** Ask Shortest Path for a path. A no-op if we're already waiting on the same target. */
    public void request(WorldPoint start, WorldPoint target) {
        if (pendingId != null && target.equals(pendingTarget)) return;
        pendingId = ID_PREFIX + (nextId++);
        pendingTarget = target;
        updatesWaiting = 0;
        latest = null;

        Map<String, Object> data = new HashMap<>();
        data.put("id", pendingId);
        data.put("start", start);
        data.put("target", target);
        if (config.recordTrace()) log.info("[RP-TRACE] SP ASK {} from {} to {}", pendingId, start, target);
        eventBus.post(new PluginMessage(NAMESPACE, "query", data));
    }

    /** Returns the answer to the pending query for this target once it has arrived, else null. */
    public Result takeResult(WorldPoint target) {
        Result r = latest;
        if (r == null || pendingId == null || !pendingId.equals(r.id)) return null;
        boolean forTarget = target.equals(pendingTarget);
        reset();
        return forTarget ? r : null;
    }

    /** Forget any in-flight query, so a late answer to it is ignored. */
    public void reset() {
        pendingId = null;
        pendingTarget = null;
        updatesWaiting = 0;
        latest = null;
    }

    /**
     * Shortest Path's "transports" list: per jump its origin, destination, objectInfo ("Climb-down
     * Ladder 2147", none for a teleport) and displayInfo ("Guardians of the Rift Minigame Teleport").
     */
    private static List<Transport> jumps(Object raw) {
        List<Transport> out = new ArrayList<>();
        if (!(raw instanceof List)) return out;
        for (Object o : (List<?>) raw) {
            if (!(o instanceof Map)) continue;
            Map<?, ?> m = (Map<?, ?>) o;
            if (!(m.get("origin") instanceof WorldPoint) || !(m.get("destination") instanceof WorldPoint)) continue;
            String object = m.get("objectInfo") instanceof String ? ((String) m.get("objectInfo")).trim() : "";
            String display = m.get("displayInfo") instanceof String ? ((String) m.get("displayInfo")).trim() : "";
            int objectId = -1;
            String action = object;
            Matcher id = Pattern.compile("^(.*\\S)\\s+(\\d+)$").matcher(object);
            if (id.matches()) {
                action = id.group(1);
                objectId = Integer.parseInt(id.group(2));
            }
            boolean teleport = object.isEmpty();
            String text = teleport ? (display.isEmpty() ? "Teleport" : "Teleport: " + display)
                : (action.isEmpty() ? display : action);
            out.add(new Transport((WorldPoint) m.get("origin"),
                (WorldPoint) m.get("destination"), text.isEmpty() ? null : text, objectId, teleport));
        }
        return out;
    }

    private void onResult(Map<String, Object> data) {
        Object id = data.get("id");
        if (!(id instanceof String) || !((String) id).startsWith(ID_PREFIX)) return;

        List<WorldPoint> path = new ArrayList<>();
        Object rawPath = data.get("path");
        if (rawPath instanceof List) {
            for (Object o : (List<?>) rawPath) {
                if (o instanceof WorldPoint) path.add((WorldPoint) o);
            }
        }
        boolean reached = Boolean.TRUE.equals(data.get("reached"));
        boolean cancelled = "CANCELLED".equals(data.get("reason"));
        if (config.recordTrace()) {
            log.info("[RP-TRACE] SP REPLY {} reached={} reason={} tiles={} end={} closest={} jumps={} transports={}", id,
                reached, data.get("reason"), path.size(), path.isEmpty() ? null : path.get(path.size() - 1),
                data.get("closest"), PathfinderOverlay.describeJumps(path), data.get("transports"));
        }
        latest = new Result((String) id, path, reached, cancelled, jumps(data.get("transports")));
    }

    // ------------------------------------------------------------------ hand-off

    /**
     * Make {@code target} Shortest Path's target, starting from the player. A no-op while it
     * already is, so Shortest Path keeps its own path (it recalculates as the player moves).
     */
    public void show(WorldPoint target) {
        if (target.equals(shown) && !resend) return;
        shown = target;
        resend = false;
        releaseId = null;   // a clear still waiting on its getTarget answer is no longer wanted
        releasing = null;
        Map<String, Object> data = new HashMap<>();
        data.put("target", target);
        if (config.recordTrace()) log.info("[RP-TRACE] SP TARGET {}", target);
        eventBus.post(new PluginMessage(NAMESPACE, "path", data));
    }

    /** Send the current target again on the next update (the step's destination may have moved). */
    public void resend() {
        resend = true;
    }

    /**
     * Take Route Planner's target off Shortest Path, if it set one. Shortest Path is asked for its
     * current target first, and it's only cleared if that is still ours (see onCurrentTarget).
     */
    public void release() {
        resend = false;
        if (shown == null) return;
        WorldPoint target = shown;
        shown = null;
        if (!isShortestPathEnabled()) return;   // a stopped Shortest Path has already dropped it
        releasing = target;
        releaseId = ID_PREFIX + (nextId++);
        Map<String, Object> data = new HashMap<>();
        data.put("id", releaseId);
        eventBus.post(new PluginMessage(NAMESPACE, "getTarget", data));
    }

    /** On shut-down: clear our target straight away, since the getTarget answer would come too late. */
    public void shutDown() {
        reset();
        if (shown != null && isShortestPathEnabled()) clear(shown);
        shown = null;
        resend = false;
        releaseId = null;
        releasing = null;
    }

    private void clear(WorldPoint target) {
        if (config.recordTrace()) log.info("[RP-TRACE] SP CLEAR {}", target);
        eventBus.post(new PluginMessage(NAMESPACE, "clear", new HashMap<>()));
    }

    private void onCurrentTarget(Map<String, Object> data) {
        if (releaseId == null || !releaseId.equals(data.get("id"))) return;
        WorldPoint target = releasing;
        releaseId = null;
        releasing = null;
        // Still ours: Shortest Path shows a path to exactly the target we gave it
        Object targets = data.get("target");
        boolean ours = Boolean.TRUE.equals(data.get("set")) && targets instanceof List
            && ((List<?>) targets).size() == 1 && target.equals(((List<?>) targets).get(0));
        if (ours) {
            clear(target);
        } else if (config.recordTrace()) {
            log.info("[RP-TRACE] SP KEEP target {} (not ours, or already gone)", targets);
        }
    }

    @Subscribe
    public void onPluginMessage(PluginMessage message) {
        if (!NAMESPACE.equals(message.getNamespace()) || message.getData() == null) return;
        if ("result".equals(message.getName())) onResult(message.getData());
        else if ("currentTarget".equals(message.getName())) onCurrentTarget(message.getData());
    }
}
