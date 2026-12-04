package dev.shadowsoffire.apotheosis.config;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class CombatFormulaTest {
    @Test
    void optionalOverridesUseTheDeclaredVariables() {
        assertNull(CombatFormula.compile("armorFormula", "  ", "a"));
        var prot = CombatFormula.compile("protectionFormula", "1 / (1 + protPoints)", "protPoints");
        var a = CombatFormula.compile("armorAFormula", "MAX(10, damage / 2)", "damage");
        var armor = CombatFormula.compile("armorFormula", "a / (a + armor) + toughness / damage", "a", "damage", "armor", "toughness");
        var bypass = CombatFormula.compile("toughnessFormula", "MIN(1, toughness / (damage + armor))", "damage", "armor", "toughness");
        assertEquals(0.25F, prot.evaluateOr(1F, 3F));
        assertEquals(15F, a.evaluateOr(10F, 30F));
        assertEquals(0.6F, armor.evaluateOr(0F, 15F, 30F, 15F, 3F), 0.0001F);
        assertEquals(0.5F, bypass.evaluateOr(0F, 6F, 2F, 4F));
        assertEquals(0.25F, bypass.evaluateOr(0F, 6F, 2F, 2F));
    }

    @Test
    void rejectsInvalidExpressionsAndRecoversFromSingularInputs() {
        assertThrows(IllegalArgumentException.class, () -> CombatFormula.compile("armorFormula", "a + missing", "a"));
        assertThrows(IllegalArgumentException.class, () -> CombatFormula.compile("armorFormula", "1 2", "a"));
        assertThrows(IllegalArgumentException.class, () -> CombatFormula.compile("armorFormula", "a + 1 / 0", "a"));
        var atTen = CombatFormula.compile("armorAFormula", "1 / (damage - 10)", "damage");
        assertEquals(0.5F, atTen.evaluateOr(10F, 12F));
        var reciprocal = CombatFormula.compile("armorAFormula", "1 / damage", "damage");
        assertEquals(10F, reciprocal.evaluateOr(10F, 0F));
        assertEquals(0.5F, reciprocal.evaluateOr(10F, 2F));
    }
}
