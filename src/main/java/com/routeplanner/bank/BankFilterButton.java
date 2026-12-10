package com.routeplanner.bank;

import com.routeplanner.RoutePlannerPlugin;
import com.routeplanner.model.RouteStep;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.*;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.bank.BankSearch;
import net.runelite.client.util.*;
import javax.inject.*;
import java.awt.image.BufferedImage;
import java.util.*;

/**
 * The Route Planner tab in the bank: a game-style square button with the plugin's icon, at the
 * top right of the bank like Quest Helper's. Clicking it shows only the current step's items in
 * the bank grid and puts the step in the bank title; any other tab, "View all items" or a
 * search turns it off, the same as switching between real bank tabs.
 */
@Slf4j
@Singleton
public class BankFilterButton {

    private static final String TAB_NAME = "Route Planner";
    private static final int BANK_GROUP_ID = 12;

    // The game's own small square button, as used by its bank buttons (and Quest Helper's tab)
    private static final int BUTTON_SPRITE = 195;
    private static final int BUTTON_SPRITE_SELECTED = 196;
    private static final int TAB_SOUND = 2266;
    /** Our icon, registered under an id the game doesn't use. */
    private static final int ICON_SPRITE = -21470;

    // Placement: Quest Helper's tab sits at x=408; ours goes just left of it, or there if it's absent.
    private static final int SIZE = 25;
    private static final int QUEST_HELPER_X = 408;
    private static final int Y = 5;

    @Inject private Client client;
    @Inject private RoutePlannerPlugin plugin;
    @Inject private BankItemManager bankItemManager;
    @Inject private BankSearch bankSearch;
    @Inject private ItemManager itemManager;

    private boolean filterActive;
    private RouteStep filteredStep;
    private Widget background;
    private Widget icon;
    private boolean iconRegistered;
    private BufferedImage iconSource; // the plugin icon the sprite was made from
    /** The filtered step's item-list names, without quantities; read again each time the bank is built. */
    private final Set<String> wantedNames = new HashSet<>();

    @Subscribe
    public void onWidgetLoaded(WidgetLoaded event) {
        if (event.getGroupId() == BANK_GROUP_ID) {
            background = null;
            icon = null;
            filterActive = false;
            filteredStep = null;
        }
    }

    @Subscribe
    public void onWidgetClosed(WidgetClosed event) {
        if (event.getGroupId() == BANK_GROUP_ID) {
            background = null;
            icon = null;
            filterActive = false;
            filteredStep = null;
        }
    }

    @Subscribe
    public void onScriptPostFired(ScriptPostFired event) {
        if (event.getScriptId() != ScriptID.BANKMAIN_BUILD) return;
        createTab();
        if (filterActive && filteredStep != null) {
            Widget title = client.getWidget(InterfaceID.Bankmain.TITLE);
            if (title != null) title.setText("Route: " + filteredStep.getName());
        }
    }

    /**
     * Filters the bank while the game builds it, so every slot is checked whichever tab it's in or
     * however far down it is. Runs after Bank Tags and Quest Helper, which answer the same callbacks.
     */
    @Subscribe(priority = -1)
    public void onScriptCallbackEvent(ScriptCallbackEvent event) {
        if (!filterActive) return;
        int[] stack = client.getIntStack();
        int size = client.getIntStackSize();
        switch (event.getEventName()) {
            case "getSearchingTagTab": // keeps the server from switching back to a real tab
                stack[size - 1] = 1;
                break;
            case "bankBuildTab": // one continuous grid, without tab separators
                readWantedNames();
                stack[size - 1] = 1;
                break;
            case "bankSearchFilter": // item id on top, whether to show it below
                stack[size - 2] = isWanted(stack[size - 1]) ? 1 : 0;
                break;
            default:
                break;
        }
    }

    private void readWantedNames() {
        wantedNames.clear();
        filteredStep = stepWithItems();
        if (filteredStep == null) return;
        for (List<String> group : bankItemManager.parseItemList(filteredStep.getItemList())) {
            for (String alt : group) wantedNames.add(bankItemManager.parseItemName(alt));
        }
    }

    private boolean isWanted(int itemId) {
        if (itemId <= 0) return false;
        String name = itemManager.getItemComposition(itemId).getName();
        return wantedNames.stream().anyMatch(wanted -> BankItemManager.nameMatches(wanted, name));
    }

    /** The step changed while the bank is open: show or hide the tab, and drop a stale filter. */
    @Subscribe
    public void onGameTick(GameTick tick) {
        if (background == null) return;
        RouteStep step = stepWithItems();
        boolean show = step != null;
        if (background.isHidden() == show) {
            background.setHidden(!show);
            if (icon != null) icon.setHidden(!show);
        }
        if (filterActive && step != filteredStep) {
            if (step == null) turnOff(true);
            else showFiltered();
        }
    }

    /** Another tab, "View all items" or the search box replaces our view, like any bank tab. */
    @Subscribe
    public void onMenuOptionClicked(MenuOptionClicked event) {
        if (!filterActive) return;
        String option = event.getMenuOption();
        if (option == null || isOurTab(event)) return;
        if (option.startsWith("View tab") || option.startsWith("View tag tab") || option.equals("View all items")
            || option.startsWith("Potion store") || option.equals("Search")) {
            turnOff(false);
        }
    }

    /** Our own tab's click (matched by widget, since the menu text isn't reliable to compare). */
    private boolean isOurTab(MenuOptionClicked event) {
        if (background != null && event.getParam1() == InterfaceID.Bankmain.UNIVERSE
            && event.getParam0() == background.getIndex()) return true;
        String target = event.getMenuTarget();
        return target != null && Text.removeTags(target).contains(TAB_NAME);
    }

    private RouteStep stepWithItems() {
        if (plugin.getActiveRoute() == null) return null;
        RouteStep step = plugin.getActiveRoute().getActiveStep();
        return step != null && step.getItemList() != null && !step.getItemList().trim().isEmpty() ? step : null;
    }

    private void createTab() {
        Widget parent = client.getWidget(InterfaceID.Bankmain.UNIVERSE);
        if (parent == null || parent.isHidden()) return;
        int x = questHelperTabPresent(parent) ? QUEST_HELPER_X - SIZE - 3 : QUEST_HELPER_X;
        registerIcon();
        if (background != null && stillThere(parent)) {
            // Quest Helper may have added its tab after ours: keep to its left
            if (background.getOriginalX() != x) {
                background.setOriginalX(x);
                background.revalidate();
                if (icon != null) { icon.setOriginalX(x + 3); icon.revalidate(); }
            }
            refreshSprites();
            return;
        }
        registerIcon();

        background = parent.createChild(-1, WidgetType.GRAPHIC);
        background.setOriginalWidth(SIZE);
        background.setOriginalHeight(SIZE);
        background.setOriginalX(x);
        background.setOriginalY(Y);
        background.setSpriteId(filterActive ? BUTTON_SPRITE_SELECTED : BUTTON_SPRITE);
        background.setAction(0, "View tab");
        background.setName("<col=ff9040>" + TAB_NAME + "</col>");
        background.setHasListener(true);
        background.setOnOpListener((JavaScriptCallback) e -> toggle());
        background.revalidate();

        icon = parent.createChild(-1, WidgetType.GRAPHIC);
        icon.setOriginalWidth(SIZE - 6);
        icon.setOriginalHeight(SIZE - 6);
        icon.setOriginalX(x + 3);
        icon.setOriginalY(Y + 3);
        icon.setSpriteId(ICON_SPRITE);
        icon.revalidate();

        boolean show = stepWithItems() != null;
        background.setHidden(!show);
        icon.setHidden(!show);
    }

    /** The bank can rebuild its interface and drop children we added; check ours survived. */
    private boolean stillThere(Widget parent) {
        Widget[] kids = parent.getDynamicChildren();
        if (kids == null) return false;
        for (Widget w : kids) {
            if (w != null && w.getName() != null && w.getName().contains(TAB_NAME)) return true;
        }
        return false;
    }

    /** Quest Helper adds a tab named "quest-helper" at the same spot; make room for it. */
    private static boolean questHelperTabPresent(Widget parent) {
        Widget[] kids = parent.getDynamicChildren();
        if (kids == null) return false;
        for (Widget w : kids) {
            if (w != null && w.getName() != null && w.getName().contains("quest-helper")) return true;
        }
        return false;
    }

    /** The plugin's icon as a game sprite, so it sits on the button like the game's own icons. */
    private void registerIcon() {
        BufferedImage img = plugin.getRouteIcon();
        if (img == null) img = ImageUtil.loadImageResource(RoutePlannerPlugin.class, "route_icon.png");
        if (iconRegistered && img == iconSource) return; // still current (re-made once the orb loads)
        iconSource = img;
        try {
            BufferedImage scaled = ImageUtil.resizeImage(img, SIZE - 6, SIZE - 6);
            SpritePixels sprite = ImageUtil.getImageSpritePixels(scaled, client);
            client.getSpriteOverrides().put(ICON_SPRITE, sprite);
            iconRegistered = true;
        } catch (RuntimeException e) {
            log.warn("Route Planner: couldn't load the bank tab icon", e);
        }
    }

    private void refreshSprites() {
        if (background != null) {
            background.setSpriteId(filterActive ? BUTTON_SPRITE_SELECTED : BUTTON_SPRITE);
            background.revalidate();
        }
    }

    private void toggle() {
        client.playSoundEffect(TAB_SOUND);
        if (filterActive) {
            turnOff(true);
        } else {
            filterActive = true;
            refreshSprites();
            showFiltered();
        }
    }

    /** @param resetBank put the normal bank view back (not needed when another tab takes over). */
    private void turnOff(boolean resetBank) {
        filterActive = false;
        filteredStep = null;
        refreshSprites();
        if (resetBank) bankSearch.reset(true);
    }

    /** Rebuild the bank from the top with the filter on, leaving any real tab or the potion store. */
    private void showFiltered() {
        client.setVarbit(VarbitID.BANK_CURRENTTAB, 0);
        Widget itemContainer = client.getWidget(InterfaceID.Bankmain.ITEMS);
        if (itemContainer != null) itemContainer.setScrollY(0);
        bankSearch.reset(true);
    }

    public void reset() {
        boolean wasActive = filterActive;
        filterActive = false;
        if (wasActive) bankSearch.reset(true);
        filteredStep = null;
        background = null;
        icon = null;
        if (iconRegistered) {
            client.getSpriteOverrides().remove(ICON_SPRITE);
            iconRegistered = false;
        }
    }
}
