package com.steve.ai.autonomy.needs;

/**
 * Raw server-side measurements behind the bars.
 *
 * @param carriedNutrition total nutrition of the food in the inventory
 * @param covered          true when the sky is not visible from Steve's head
 * @param pickaxe          remaining durability of the best pickaxe, 0 to 1 (0 when there is none)
 * @param weapon           same as pickaxe, for the best sword or axe
 * @param armor            share of armor slots in use, 0 to 1
 * @param excessSlots      slots that hold things Steve could put away
 */
public record NeedReadings(
    float health,
    float maxHealth,
    int carriedNutrition,
    boolean night,
    boolean covered,
    double pickaxe,
    double weapon,
    double armor,
    int freeSlots,
    int totalSlots,
    int excessSlots
) {
}
