package com.routeplanner;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.eventbus.*;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.plugins.*;
import javax.inject.*;
import java.util.*;

/**
 * Optional bridge to the Shortest Path plugin's cross-plugin API
 * (https://github.com/Skretzo/shortest-path/blob/master/docs/Cross-plugin-communication.md).
 *
 * Plugin Hub plugins can't share classes, so this talks to Shortest Path purely through
 * PluginMessage events. With the Shortest Path pathfinder picked, the step's destination is
 * handed to Shortest Path as its target (a "path" message, the same as its "Set Target" menu
 * option), and Shortest Path finds, draws and keeps up to date the route there, with its own
 * teleport, item and transport highlights. Route Planner draws no path of its own meanwhile.
 *
 * When the route no longer needs it, the target is cleared again, but only if it is still the
 * one Route Planner set: a "getTarget" asks first, so a target the user set by hand is kept.
 *
 * Everything here runs on the client thread: Shortest Path answers getTarget with
 * clientThread.invokeLater, and the rest is called from PathfinderOverlay.onGameTick.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ShortestPathBridge {

    private static final String NAMESPACE = "shortestpath";
    private static final String PLUGIN_NAME = "Shortest Path";
    private static final String ID_PREFIX = "routeplanner-";

    private final EventBus eventBus;
    private final PluginManager pluginManager;
    private final RoutePlannerConfig config;

    private int nextId = 0;
    /** The target Route Planner last gave Shortest Path, or null when it has none of ours. */
    private WorldPoint shown;
    /** Send the target again on the next show(), even if it hasn't changed. */
    private boolean resend;
    /** The getTarget asked before clearing, and the target it is meant to clear. */
    private String releaseId;
    private WorldPoint releasing;

    /** True when the user picked Shortest Path and it's installed and enabled. */
    public boolean isActive() {
        return config.pathfinder() == PathfinderMode.SHORTEST_PATH && isShortestPathEnabled();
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
     * current target first, and it's only cleared if that is still ours (see onPluginMessage).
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

    @Subscribe
    public void onPluginMessage(PluginMessage message) {
        if (!NAMESPACE.equals(message.getNamespace()) || !"currentTarget".equals(message.getName())) return;
        Map<String, Object> data = message.getData();
        if (releaseId == null || data == null || !releaseId.equals(data.get("id"))) return;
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
}
