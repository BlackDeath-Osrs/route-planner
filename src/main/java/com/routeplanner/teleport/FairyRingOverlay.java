package com.routeplanner.teleport;

import com.routeplanner.RoutePlannerPlugin;
import com.routeplanner.model.RouteStep;
import com.routeplanner.util.HighlightColors;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;
import net.runelite.client.ui.overlay.*;
import javax.inject.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;

/**
 * In the fairy ring interface, for a fairy ring step: lights the code's travel log entry and circles
 * the code's letters on the dials still to turn, then the Teleport button once all three show it.
 */
@Singleton
public class FairyRingOverlay extends Overlay {

    private static final int[][] DIAL_BUTTONS = {
        {InterfaceID.Fairyrings._1_CLOCKWISE, InterfaceID.Fairyrings._1_ANTICLOCKWISE},
        {InterfaceID.Fairyrings._2_CLOCKWISE, InterfaceID.Fairyrings._2_ANTICLOCKWISE},
        {InterfaceID.Fairyrings._3_CLOCKWISE, InterfaceID.Fairyrings._3_ANTICLOCKWISE},
    };

    private final Client client;
    private final RoutePlannerPlugin plugin;

    @Inject
    public FairyRingOverlay(Client client, RoutePlannerPlugin plugin) {
        this.client = client;
        this.plugin = plugin;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.ABOVE_WIDGETS);
    }

    @Override
    public Dimension render(Graphics2D graphics) {
        if (plugin.getActiveRoute() == null) return null;
        RouteStep step = plugin.getActiveRoute().getActiveStep();
        if (!FairyRings.isFairyRingStep(step)) return null;
        Widget confirm = client.getWidget(InterfaceID.Fairyrings.CONFIRM);
        if (confirm == null || confirm.isHidden()) return null;

        String code = step.getTeleportNexus();
        if (FairyRings.normalize(code).equals(FairyRings.dialledCode(client))) {
            highlight(graphics, confirm);
            return null;
        }
        // A code already in the travel log sets all three dials with one click; the code's letters
        // light up too, for turning the dials by hand
        highlightLogEntry(graphics, code);
        String want = FairyRings.normalize(code);
        boolean lit = false;
        for (int dial = 0; want != null && want.length() == 3 && dial < 3; dial++) {
            int turns = FairyRings.turns(client, dial, code);
            if (turns == 0) continue;   // this dial already shows its letter
            lit |= highlightLetter(graphics, want.charAt(dial), turns);
        }
        if (lit) return null;
        // The letters aren't on screen: the button that turns the next dial instead
        for (int dial = 0; dial < 3; dial++) {
            int turns = FairyRings.turns(client, dial, code);
            if (turns == 0) continue;
            highlight(graphics, client.getWidget(DIAL_BUTTONS[dial][turns > 0 ? 0 : 1]));
            return null;
        }
        highlight(graphics, confirm);
        return null;
    }

    /**
     * Highlights the code's travel log entry, or the log's scrollbar while the entry is scrolled
     * out of view. False when the log doesn't list the code (never visited, or searched away).
     */
    private boolean highlightLogEntry(Graphics2D graphics, String code) {
        int id = FairyRings.logEntry(code);
        if (id < 0) return false;
        if (highlightFavourite(graphics, code)) return true;
        Widget entry = client.getWidget(id);
        Widget list = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
        if (entry == null || entry.isHidden() || list == null || list.isHidden()) return false;
        Rectangle view = list.getBounds();
        Rectangle b = entry.getBounds();
        if (view == null || b == null || b.width <= 0) return false;
        if (view.contains(b)) {
            highlight(graphics, entry);
        } else {
            highlight(graphics, client.getWidget(InterfaceID.FairyringsLog.SCROLLBAR));
        }
        return true;
    }

    private static final int[] FAVE_ROWS = {
        InterfaceID.FairyringsLog.FAVE_1, InterfaceID.FairyringsLog.FAVE_2, InterfaceID.FairyringsLog.FAVE_3,
        InterfaceID.FairyringsLog.FAVE_4, InterfaceID.FairyringsLog.FAVE_5, InterfaceID.FairyringsLog.FAVE_6,
        InterfaceID.FairyringsLog.FAVE_7, InterfaceID.FairyringsLog.FAVE_8, InterfaceID.FairyringsLog.FAVE_9,
        InterfaceID.FairyringsLog.FAVE_10};
    private static final int[] FAVE_CODES = {
        InterfaceID.FairyringsLog.FAVE_CODE_1, InterfaceID.FairyringsLog.FAVE_CODE_2, InterfaceID.FairyringsLog.FAVE_CODE_3,
        InterfaceID.FairyringsLog.FAVE_CODE_4, InterfaceID.FairyringsLog.FAVE_CODE_5, InterfaceID.FairyringsLog.FAVE_CODE_6,
        InterfaceID.FairyringsLog.FAVE_CODE_7, InterfaceID.FairyringsLog.FAVE_CODE_8, InterfaceID.FairyringsLog.FAVE_CODE_9,
        InterfaceID.FairyringsLog.FAVE_CODE_10};

    /** A favourited code sits in its own row at the top of the travel log, not in the list below. */
    private boolean highlightFavourite(Graphics2D graphics, String code) {
        String want = FairyRings.normalize(code);
        for (int i = 0; i < FAVE_CODES.length; i++) {
            Widget codeText = client.getWidget(FAVE_CODES[i]);
            if (codeText == null || codeText.isHidden() || codeText.getText() == null) continue;
            String shown = Text.removeTags(codeText.getText()).replaceAll("[^A-Za-z]", "").toUpperCase(java.util.Locale.ROOT);
            if (!shown.startsWith(want)) continue;
            Widget row = client.getWidget(FAVE_ROWS[i]);
            highlight(graphics, row != null && !row.isHidden() && row.getWidth() > 0 ? row : codeText);
            return true;
        }
        return false;
    }

    /** Each dial's letters, in the order of the letter widgets: A-D, I-L, P-S. */
    private static final String LETTERS = "ABCDIJKLPQRS";
    private static final int[] LETTER_WIDGETS = {
        InterfaceID.Fairyrings.A, InterfaceID.Fairyrings.B, InterfaceID.Fairyrings.C, InterfaceID.Fairyrings.D,
        InterfaceID.Fairyrings.I, InterfaceID.Fairyrings.J, InterfaceID.Fairyrings.K, InterfaceID.Fairyrings.L,
        InterfaceID.Fairyrings.P, InterfaceID.Fairyrings.Q, InterfaceID.Fairyrings.R, InterfaceID.Fairyrings.S};

    /** How far a mushroom sits from its wheel's centre, and how wide it is, in letter-widget widths. */
    private static final double MUSHROOM_OFFSET = 1.5;
    private static final double MUSHROOM_SIZE = 1.85;

    /**
     * Circles the mushroom showing {@code letter}, {@code turns} places round from the bottom (the
     * letter dialled now, in the order the dial turns): 1 is the right one, 2 the top, -1 the left. The letter widgets all sit
     * at their wheel's centre and the wheel turns as a model, so the mushroom is placed from that.
     * False when the wheel isn't on screen.
     */
    private boolean highlightLetter(Graphics2D graphics, char letter, int turns) {
        int i = LETTERS.indexOf(letter);
        Rectangle hub = i < 0 ? null : bounds(client.getWidget(LETTER_WIDGETS[i]));
        if (hub == null) return false;
        double unit = hub.width;
        double cx = hub.getCenterX(), cy = hub.getCenterY();
        if (turns == 1) cx += MUSHROOM_OFFSET * unit;
        else if (turns == 2) cy -= MUSHROOM_OFFSET * unit;
        else cx -= MUSHROOM_OFFSET * unit;
        double d = MUSHROOM_SIZE * unit;
        HighlightColors.paint(graphics, new Ellipse2D.Double(cx - d / 2, cy - d / 2, d, d),
            plugin.getConfig().npcHighlightColor());
        return true;
    }

    private static Rectangle bounds(Widget w) {
        if (w == null || w.isHidden()) return null;
        Rectangle b = w.getBounds();
        return b == null || b.width <= 0 || b.height <= 0 ? null : b;
    }

    private void highlight(Graphics2D graphics, Widget w) {
        if (w == null || w.isHidden()) return;
        Rectangle b = w.getBounds();
        if (b == null || b.width <= 0) return;
        Color c = plugin.getConfig().npcHighlightColor();
        HighlightColors.paint(graphics, b, c);
    }
}
