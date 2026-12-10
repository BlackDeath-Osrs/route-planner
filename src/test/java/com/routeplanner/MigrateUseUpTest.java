package com.routeplanner;

import com.routeplanner.model.ItemMode;
import com.routeplanner.model.RouteStep;
import com.routeplanner.model.StepType;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class MigrateUseUpTest {

    private static RouteStep step(String name, String items, String npc, ItemMode mode) {
        RouteStep s = new RouteStep(name, StepType.LOCATION, null, -1);
        s.setItemList(items);
        s.setNpcHighlight(npc);
        s.setItemMode(mode);
        return s;
    }

    @Test
    public void oldNotingAndCleaningStepsBecomeUseUp() {
        RouteStep note = step("Note White berries with the Tool Leprechaun", "White berries", "Tool Leprechaun", null);
        note.migrateUseUp();
        assertEquals(ItemMode.USE_UP, note.getItemMode());

        RouteStep clean = step("Clean the grimy herbs at Catherby", "Grimy *", null, ItemMode.BANK);
        clean.migrateUseUp();
        assertEquals(ItemMode.USE_UP, clean.getItemMode());
    }

    @Test
    public void otherItemStepsAreLeftAlone() {
        RouteStep bank = step("Withdraw", "Spade, White berries", null, ItemMode.BANK);
        bank.migrateUseUp();
        assertEquals(ItemMode.BANK, bank.getItemMode());

        RouteStep shop = step("Note things", "Rake", "Tool Leprechaun", ItemMode.SHOP);
        shop.migrateUseUp();
        assertEquals(ItemMode.SHOP, shop.getItemMode());
    }

    @Test
    public void oldPatchStepsLookUpTheirPatch() {
        net.runelite.api.coords.WorldPoint at = new net.runelite.api.coords.WorldPoint(1239, 3728, 0);
        RouteStep herb = new RouteStep("Harvest and replant the herb patch at Farming Guild", StepType.LOCATION, at, -1);
        herb.migrateFarmPatch();
        assertEquals(-1, herb.getFarmPatchId());
        org.junit.Assert.assertTrue(herb.isFarmReplant());

        RouteStep bush = new RouteStep("Tend the bush patch", StepType.LOCATION, at, -1);
        bush.migrateFarmPatch();
        assertEquals(-1, bush.getFarmPatchId());
        org.junit.Assert.assertFalse(bush.isFarmReplant());

        RouteStep tele = new RouteStep("Teleport: Ardy cloak 2+: Farm patch", StepType.LOCATION, at, -1);
        tele.migrateFarmPatch();
        assertEquals(0, tele.getFarmPatchId());
    }

    @Test
    public void recordedTravelCompletesOnArrival() {
        RouteStep travel = new RouteStep("Travel to Champions' Guild", StepType.LOCATION, null, -1);
        travel.setNoteText("Recorded travel (last action: Teleport Chronicle). Edit to describe how to get here.");
        travel.migrateRecordedTravel();
        org.junit.Assert.assertTrue(travel.isNoteAutoComplete());

        RouteStep own = new RouteStep("Varrock", StepType.LOCATION, null, -1);
        own.setNoteText("Wait here for the others.");
        own.migrateRecordedTravel();
        org.junit.Assert.assertFalse(own.isNoteAutoComplete());
    }

    @Test
    public void notingStepsDropPatchAndFarmingGoals() {
        RouteStep note = step("Note Limpwurt root with the Tool Leprechaun", "Limpwurt root", "Tool Leprechaun", ItemMode.USE_UP);
        note.setFarmPatchId(7849);
        note.setFarmReplant(true);
        note.setSkillingSkill("FARMING");
        note.setSkillingGoalType(com.routeplanner.model.SkillGoalType.XP_GAIN);
        note.setSkillingGoalValue(1);
        note.migrateChoreGoals();
        org.junit.Assert.assertFalse(note.hasFarmPatch());
        org.junit.Assert.assertFalse(note.isFarmReplant());
        org.junit.Assert.assertFalse(note.hasSkillGoal());
        assertEquals("Limpwurt root", note.getItemList());

        RouteStep patch = step("Harvest and replant the flower patch", null, null, ItemMode.BANK);
        patch.setFarmPatchId(7849);
        patch.migrateChoreGoals();
        assertEquals(7849, patch.getFarmPatchId());
    }

    @Test
    public void onlyChoresRightAfterADeadPatchAreSkipped() {
        RouteStep herb = step("Harvest and replant the herb patch", null, null, ItemMode.BANK);
        herb.setFarmPatchId(8150);
        RouteStep clean = step("Clean the grimy herbs", "Grimy *", null, ItemMode.USE_UP);
        RouteStep note = step("Note the herbs with the Tool Leprechaun", "Any herb", "Tool Leprechaun", ItemMode.USE_UP);
        RouteStep other = step("Use up the planks", "Plank", null, ItemMode.USE_UP);
        RouteStep flower = step("Harvest and replant the flower patch", null, null, ItemMode.BANK);
        flower.setFarmPatchId(7847);
        RouteStep roots = step("Note Limpwurt root with the Tool Leprechaun", "Limpwurt root", "Tool Leprechaun", ItemMode.USE_UP);
        com.routeplanner.model.RouteSection section = new com.routeplanner.model.RouteSection("s", "Falador");
        section.getSteps().addAll(java.util.Arrays.asList(herb, clean, note, other, flower, roots));
        com.routeplanner.model.Route route = new com.routeplanner.model.Route("Farm run");
        route.getSections().clear();
        route.getSections().add(section);

        herb.setFarmDead(true);
        org.junit.Assert.assertFalse(route.isChoreOfDeadPatch(clean)); // not replanted yet
        herb.setCompleted(true);
        flower.setCompleted(true);
        org.junit.Assert.assertTrue(route.isChoreOfDeadPatch(clean));
        org.junit.Assert.assertTrue(route.isChoreOfDeadPatch(note));
        org.junit.Assert.assertFalse(route.isChoreOfDeadPatch(other));
        org.junit.Assert.assertFalse(route.isChoreOfDeadPatch(roots));

        herb.resetProgress();
        org.junit.Assert.assertFalse(route.isChoreOfDeadPatch(clean));
    }
}
