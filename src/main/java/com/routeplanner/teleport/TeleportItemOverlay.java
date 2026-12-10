package com.routeplanner.teleport;

import com.routeplanner.RoutePlannerPlugin;
import com.routeplanner.model.RouteStep;
import com.routeplanner.util.HighlightColors;
import net.runelite.api.*;
import net.runelite.api.gameval.*;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.*;
import javax.inject.*;
import java.awt.*;
import net.runelite.api.gameval.InventoryID;

/**
 * Highlights a teleport item in the inventory, or in the equipment tab when it's worn (e.g. a
 * construction cape), for the active step, when that step is an item-teleport. Matches ANY
 * charge state the player is holding (e.g. glory(3) or glory(6)).
 * Highlight only: the plugin never clicks or operates the item.
 */
@Singleton
public class TeleportItemOverlay extends Overlay {
    // Inventory widget group; children carry per-slot item ids and bounds.
    private static final int INVENTORY_GROUP = 149;

    /** Equipment tab slot widgets, indexed by EquipmentInventorySlot index (gaps are unused). */
    private static final int[] WORN_SLOT_WIDGETS = new int[14];
    static {
        WORN_SLOT_WIDGETS[0] = InterfaceID.Wornitems.SLOT0;    // head
        WORN_SLOT_WIDGETS[1] = InterfaceID.Wornitems.SLOT1;    // cape
        WORN_SLOT_WIDGETS[2] = InterfaceID.Wornitems.SLOT2;    // amulet
        WORN_SLOT_WIDGETS[3] = InterfaceID.Wornitems.SLOT3;    // weapon
        WORN_SLOT_WIDGETS[4] = InterfaceID.Wornitems.SLOT4;    // body
        WORN_SLOT_WIDGETS[5] = InterfaceID.Wornitems.SLOT5;    // shield
        WORN_SLOT_WIDGETS[7] = InterfaceID.Wornitems.SLOT7;    // legs
        WORN_SLOT_WIDGETS[9] = InterfaceID.Wornitems.SLOT9;    // gloves
        WORN_SLOT_WIDGETS[10] = InterfaceID.Wornitems.SLOT10;  // boots
        WORN_SLOT_WIDGETS[12] = InterfaceID.Wornitems.SLOT12;  // ring
        WORN_SLOT_WIDGETS[13] = InterfaceID.Wornitems.SLOT13;  // ammo
    }

    /** The item worn in an equipment tab slot, by the slot's widget id; -1 if it isn't a slot or is empty. */
    public static int wornItemId(Client client, int slotWidgetId) {
        ItemContainer worn = client.getItemContainer(InventoryID.WORN);
        if (worn == null || slotWidgetId <= 0) return -1;
        for (int slot = 0; slot < WORN_SLOT_WIDGETS.length; slot++) {
            if (WORN_SLOT_WIDGETS[slot] != slotWidgetId) continue;
            Item item = worn.getItem(slot);
            return item != null ? item.getId() : -1;
        }
        return -1;
    }

    private final Client client;
    private final RoutePlannerPlugin plugin;

    @Inject
    public TeleportItemOverlay(Client client, RoutePlannerPlugin plugin) {
        this.client = client;
        this.plugin = plugin;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.ABOVE_WIDGETS);
    }

    @Override
    public Dimension render(Graphics2D graphics) {
        if (plugin.getActiveRoute() == null) return null;
        RouteStep step = plugin.getActiveRoute().getActiveStep();
        if (step == null) return null;

        String itemTele = step.getTeleportItem();
        if (itemTele == null || itemTele.trim().isEmpty()) return null;

        TeleportItem tele = TeleportItems.getByDisplayName(itemTele);
        if (tele == null) return null;

        Widget inv = client.getWidget(INVENTORY_GROUP, 0);
        if (inv != null && !inv.isHidden()) {
            for (Widget item : inventoryItemWidgets(inv)) {
                if (item == null || item.isHidden()) continue;
                if (tele.matchesItemId(item.getItemId())) highlight(graphics, item.getBounds());
            }
        }

        // Worn items: the equipment tab's slot widgets don't carry item ids, so match the
        // worn-items container and highlight that slot's widget (only drawn while the tab is open).
        ItemContainer worn = client.getItemContainer(InventoryID.WORN);
        if (worn != null) {
            Item[] items = worn.getItems();
            for (int slot = 0; slot < items.length && slot < WORN_SLOT_WIDGETS.length; slot++) {
                if (WORN_SLOT_WIDGETS[slot] == 0 || !tele.matchesItemId(items[slot].getId())) continue;
                Widget w = client.getWidget(WORN_SLOT_WIDGETS[slot]);
                if (w != null && !w.isHidden()) highlight(graphics, w.getBounds());
            }
        }
        return null;
    }

    private void highlight(Graphics2D graphics, Rectangle b) {
        HighlightColors.paintSlot(graphics, b, plugin.getConfig().npcHighlightColor());
    }

    /** Inventory item slots live as dynamic children of the inventory widget. */
    private Widget[] inventoryItemWidgets(Widget inv) {
        Widget[] dyn = inv.getDynamicChildren();
        if (dyn != null && dyn.length > 0) return dyn;
        Widget[] child = inv.getChildren();
        return child == null ? new Widget[0] : child;
    }
}
