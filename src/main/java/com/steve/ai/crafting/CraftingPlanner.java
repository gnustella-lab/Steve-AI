package com.steve.ai.crafting;

import com.steve.ai.inventory.SteveInventory;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Plans the steps needed to craft a target item.
 *
 * <p>Builds a dependency graph of recipes, resolves ingredients against the
 * Steve inventory, and produces an ordered list of crafting steps.</p>
 */
public class CraftingPlanner {

    /**
     * A single step in the crafting plan.
     *
     * <p>{@code recipe} is the authoritative Minecraft recipe used to assemble the result
     * (preserves NBT, count, and shaped/shapeless semantics). It may be {@code null} only when
     * the plan was produced from a non-runtime source (e.g., unit tests without Minecraft bootstrapped).</p>
     */
    public record CraftStep(
        String recipeId,
        Recipe<?> recipe,
        RecipeType<?> recipeType,
        String resultItem,
        int resultCount,
        int timesToCraft,
        List<IngredientResolver.IngredientQuantity> ingredients,
        boolean needsCraftingTable
    ) {
    }

    /**
     * The complete crafting plan.
     */
    public record CraftPlan(
        String targetItem,
        int targetQuantity,
        List<CraftStep> steps,
        List<IngredientResolver.IngredientQuantity> missingIngredients,
        boolean achievable,
        String failureReason
    ) {
        public int getTotalSteps() {
            return steps.size();
        }
    }

    /**
     * Plans the crafting of a target item.
     *
     * @param targetItem     The item to craft
     * @param targetQuantity The quantity needed
     * @param inventory      The Steve inventory
     * @param level          The server level
     * @return A craft plan with ordered steps
     */
    public static CraftPlan plan(String targetItem, int targetQuantity,
            SteveInventory inventory, ServerLevel level) {

        if (targetItem == null || targetItem.isBlank()) {
            return new CraftPlan(targetItem, targetQuantity, List.of(), List.of(),
                false, "Target item is null or blank");
        }
        targetQuantity = Math.max(1, Math.min(2_048, targetQuantity));
        if (inventory == null || level == null || level.getServer() == null) {
            return new CraftPlan(targetItem, targetQuantity, List.of(), List.of(),
                false, "Server-side inventory and level are required");
        }

        // Find the target recipe
        var targetRecipe = findRecipeForItem(level, targetItem, inventory);
        if (targetRecipe == null) {
            return new CraftPlan(targetItem, targetQuantity, List.of(), List.of(),
                false, "No recipe found for: " + targetItem);
        }

        // Build dependency graph
        RecipeDependencyGraph graph = new RecipeDependencyGraph();
        Map<String, Recipe<?>> recipeMap = new HashMap<>();

        // Collect all recipes that could be involved
        collectRelevantRecipes(level, targetItem, graph, recipeMap, new java.util.HashSet<>(),
            new java.util.HashSet<>(), inventory);

        // Table creation consumes real planks too. Include their producer even for
        // recipes (e.g. furnaces) whose own ingredients contain no wood.
        if (inventory.count(Items.CRAFTING_TABLE) == 0 && recipeMap.values().stream()
                .anyMatch(recipe -> com.steve.ai.crafting.ModernRecipes.needsCraftingTable(recipe))) {
            collectRelevantRecipes(level, "minecraft:oak_planks", graph, recipeMap,
                new java.util.HashSet<>(), new java.util.HashSet<>(), inventory);
        }

        List<String> order;
        try {
            order = graph.topologicalSort();
        } catch (RecipeDependencyGraph.CircularDependencyException e) {
            return new CraftPlan(targetItem, targetQuantity, List.of(), List.of(),
                false, "Circular dependency: " + e.getMessage());
        }

        CraftRequirements requirements = calculateRequirements(
            order, graph, targetItem, targetQuantity, inventory, recipeMap);
        List<CraftStep> steps = new ArrayList<>();
        for (String recipeId : order) {
            RecipeDependencyGraph.Node node = graph.getNode(recipeId);
            Recipe<?> recipe = recipeMap.get(recipeId);
            if (node == null || recipe == null) continue;
            int timesToCraft = requirements.craftsByRecipe().getOrDefault(recipeId, 0);
            if (timesToCraft <= 0) continue;
            steps.add(new CraftStep(
                recipeId,
                recipe,
                node.recipeType(),
                node.resultItem(),
                node.resultCount(),
                timesToCraft,
                node.ingredients(),
                com.steve.ai.crafting.ModernRecipes.needsCraftingTable(recipe)
            ));
        }

        List<IngredientResolver.IngredientQuantity> missingIngredients =
            new ArrayList<>(requirements.missingRawMaterials());

        boolean achievable = missingIngredients.isEmpty();
        String failureReason = achievable ? null : "Missing ingredients: " + missingIngredients.size();

        return new CraftPlan(targetItem, targetQuantity, steps, missingIngredients,
            achievable, failureReason);
    }

    private static net.minecraft.world.item.crafting.RecipeHolder<?> findRecipeForItem(ServerLevel level, String itemName, SteveInventory inventory) {
        var recipeManager = level.getServer().getRecipeManager();
        var recipes = recipeManager.getRecipes();
        var target = com.steve.ai.util.ModApi.item(net.minecraft.resources.Identifier.tryParse(
                itemName.contains(":") ? itemName : "minecraft:" + itemName));
        if (target == null || target == net.minecraft.world.item.Items.AIR) {
            return null;
        }

        net.minecraft.world.item.crafting.RecipeHolder<?> best = null;
        int bestMissing = Integer.MAX_VALUE;
        for (var holder : recipes) {
            Recipe<?> recipe = holder.value();
            if (!com.steve.ai.crafting.ModernRecipes.resultOf(recipe).is(target)) {
                continue;
            }
            int missing = missingIngredientKinds(recipe, inventory);
            // Nobody carries the bale: making one out of wheat to get wheat would go in circles.
            if (missing > 0 && isUnpacking(recipes, recipe, target)) continue;
            int preference = overworldPreference(recipe);
            int score = missing * 100 + preference;
            if (score < bestMissing) {
                bestMissing = score;
                best = holder;
                if (score == 0) {
                    break;
                }
            }
        }
        return best;
    }

    /** Takes a storage block apart, such as a hay bale into wheat, and packing it needs the same item. */
    private static boolean isUnpacking(java.util.Collection<net.minecraft.world.item.crafting.RecipeHolder<?>> recipes,
            Recipe<?> recipe, net.minecraft.world.item.Item target) {
        List<Ingredient> ingredients = ModernRecipes.ingredientsOf(recipe);
        if (ingredients.size() != 1) return false;
        for (ItemStack storage : ModernRecipes.itemsOf(ingredients.get(0))) {
            for (var holder : recipes) {
                List<Ingredient> packed = ModernRecipes.ingredientsOf(holder.value());
                if (ModernRecipes.resultOf(holder.value()).is(storage.getItem()) && packed.size() > 1
                        && packed.stream().allMatch(ingredient -> ingredient.test(new ItemStack(target)))) return true;
            }
        }
        return false;
    }

    private static int missingIngredientKinds(Recipe<?> recipe, SteveInventory inventory) {
        int missing = 0;
        for (var ingredient : com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe)) {
            if (ingredient.isEmpty()) {
                continue;
            }
            boolean have = false;
            if (inventory != null) {
                for (ItemStack stack : com.steve.ai.crafting.ModernRecipes.itemsOf(ingredient)) {
                    if (!stack.isEmpty() && inventory.count(stack.getItem()) > 0) {
                        have = true;
                        break;
                    }
                }
            }
            if (!have) {
                missing++;
            }
        }
        return missing;
    }

    private static int overworldPreference(Recipe<?> recipe) {
        int best = 20;
        for (var ingredient : com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe)) {
            if (ingredient.isEmpty()) {
                continue;
            }
            for (ItemStack stack : com.steve.ai.crafting.ModernRecipes.itemsOf(ingredient)) {
                if (stack.isEmpty()) {
                    continue;
                }
                Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                String id = key == null ? "" : key.toString();
                if (id.equals("minecraft:oak_planks") || id.equals("minecraft:oak_log")
                        || id.equals("minecraft:stick")) {
                    best = Math.min(best, 0);
                } else if (id.equals("minecraft:cobblestone")) {
                    best = Math.min(best, 1);
                } else if (id.contains("bamboo") || id.contains("mangrove") || id.contains("stripped")
                        || id.contains("crimson") || id.contains("warped")) {
                    best = Math.min(best, 15);
                } else if (id.endsWith("_planks") || id.endsWith("_log")) {
                    best = Math.min(best, 5);
                }
            }
        }
        return best;
    }

    private static void collectRelevantRecipes(
            ServerLevel level,
            String targetItem,
            RecipeDependencyGraph graph,
            Map<String, Recipe<?>> recipeMap,
            java.util.Set<String> visited,
            java.util.Set<String> path,
            SteveInventory inventory) {

        if (visited.contains(targetItem)) return;

        var recipeHolder = findRecipeForItem(level, targetItem, inventory);
        if (recipeHolder == null) return;
        Recipe<?> recipe = recipeHolder.value();
        // Stone comes from cobblestone and cobblestone from stone. Whatever is already being made on
        // the way here cannot be its own ingredient, so this item has to be found instead.
        if (needsAny(recipe, path)) return;
        visited.add(targetItem);

        String recipeId = recipeHolder.id().toString();
        if (recipeMap.containsKey(recipeId)) return;

        recipeMap.put(recipeId, recipeHolder.value());

        // Add to graph
        List<IngredientResolver.IngredientQuantity> ingredients = new ArrayList<>();
        for (var ingredient : com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe)) {
            if (!ingredient.isEmpty()) {
                ingredients.add(new IngredientResolver.IngredientQuantity(ingredient, 1));
            }
        }

        String resultItem = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(
            com.steve.ai.crafting.ModernRecipes.resultOf(recipe).getItem()).toString();
        int resultCount = com.steve.ai.crafting.ModernRecipes.resultOf(recipe).getCount();

        graph.addRecipe(recipeId, recipe.getType(), ingredients, resultItem, resultCount);

        // A carried bale is simply taken apart; how it was packed does not matter.
        if (isUnpacking(level.getServer().getRecipeManager().getRecipes(), recipe,
                com.steve.ai.crafting.ModernRecipes.resultOf(recipe).getItem())) return;

        path.add(resultItem);
        // Recursively collect recipes even when some matching inventory is present. A single
        // existing ingredient must not hide a dependency needed for a larger requested quantity.
        for (var ingredient : com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe)) {
            if (ingredient.isEmpty()) continue;
            for (var item : com.steve.ai.crafting.ModernRecipes.itemsOf(ingredient)) {
                String itemName = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(
                    item.getItem()).toString();
                if (findRecipeForItem(level, itemName, inventory) != null) {
                    collectRelevantRecipes(level, itemName, graph, recipeMap, visited, path, inventory);
                    break;
                }
            }
        }
        path.remove(resultItem);
    }

    private static boolean needsAny(Recipe<?> recipe, java.util.Set<String> items) {
        return ModernRecipes.ingredientsOf(recipe).stream().flatMap(ingredient -> ModernRecipes.itemsOf(ingredient).stream())
            .anyMatch(item -> items.contains(BuiltInRegistries.ITEM.getKey(item.getItem()).toString()));
    }

    private static String resolveIngredientName(net.minecraft.world.item.crafting.Ingredient ingredient) {
        if (ingredient == null || ingredient.isEmpty()) return "unknown";
        List<ItemStack> items = com.steve.ai.crafting.ModernRecipes.itemsOf(ingredient);
        if (items.isEmpty()) return "unknown";
        Identifier key = BuiltInRegistries.ITEM.getKey(items.get(0).getItem());
        return key == null ? "unknown" : key.toString();
    }

    private static CraftRequirements calculateRequirements(List<String> order,
            RecipeDependencyGraph graph, String targetItem, int targetQuantity,
            SteveInventory inventory, Map<String, Recipe<?>> recipeMap) {
        Map<String, Integer> outputDemand = new HashMap<>();
        Map<String, Integer> craftsByRecipe = new HashMap<>();
        List<IngredientResolver.IngredientQuantity> missingRawMaterials = new ArrayList<>();
        String normalizedTarget = normalizeItemId(targetItem);

        String targetRecipe = order.stream()
            .filter(recipeId -> {
                RecipeDependencyGraph.Node node = graph.getNode(recipeId);
                return node != null && normalizeItemId(node.resultItem()).equals(normalizedTarget);
            })
            .findFirst()
            .orElse(null);
        if (targetRecipe == null) {
            return new CraftRequirements(Map.of(), List.of());
        }

        outputDemand.put(targetRecipe, targetQuantity);
        InventorySupply supply = new InventorySupply(inventory);
        reserveCraftingTablePlanks(recipeMap, inventory, supply, missingRawMaterials, graph, outputDemand);

        // Dependencies are topologically before dependants, so traverse backwards to propagate
        // exact output demand from the requested item into every intermediate recipe.
        for (int index = order.size() - 1; index >= 0; index--) {
            String recipeId = order.get(index);
            RecipeDependencyGraph.Node node = graph.getNode(recipeId);
            if (node == null) continue;
            int requiredOutput = Math.max(0, outputDemand.getOrDefault(recipeId, 0));
            if (requiredOutput <= 0) continue;

            int times = ceilDiv(requiredOutput, Math.max(1, node.resultCount()));
            craftsByRecipe.put(recipeId, times);
            for (IngredientResolver.IngredientQuantity ingredient : node.ingredients()) {
                int required = safeMultiply(Math.max(0, ingredient.quantity()), times);
                int remaining = supply.consume(ingredient.ingredient(), required);
                if (remaining <= 0) continue;

                String producer = graph.findProducerForIngredient(ingredient);
                if (producer != null && graph.getNode(producer) != null) {
                    outputDemand.merge(producer, remaining, CraftingPlanner::safeAdd);
                } else {
                    missingRawMaterials.add(new IngredientResolver.IngredientQuantity(
                        ingredient.ingredient(),
                        IngredientResolver.preferredName(ingredient.ingredient(), inventory),
                        remaining));
                }
            }
        }
        return new CraftRequirements(Map.copyOf(craftsByRecipe), List.copyOf(missingRawMaterials));
    }

    private static void reserveCraftingTablePlanks(Map<String, Recipe<?>> recipeMap, SteveInventory inventory,
            InventorySupply supply, List<IngredientResolver.IngredientQuantity> missingRawMaterials,
            RecipeDependencyGraph graph, Map<String, Integer> outputDemand) {
        if (inventory != null && inventory.count(Items.CRAFTING_TABLE) > 0) {
            return;
        }
        boolean needsTable = false;
        if (recipeMap != null) {
            for (Recipe<?> recipe : recipeMap.values()) {
                if (recipe != null && com.steve.ai.crafting.ModernRecipes.needsCraftingTable(recipe)) {
                    needsTable = true;
                    break;
                }
            }
        }
        if (!needsTable) {
            return;
        }
        int remaining = supply.consumePlanks(4);
        if (remaining > 0) {
            var planks = new IngredientResolver.IngredientQuantity(
                Ingredient.of(Items.OAK_PLANKS), "minecraft:oak_planks", remaining);
            String producer = graph.findProducerForIngredient(planks);
            if (producer != null) {
                outputDemand.merge(producer, remaining, CraftingPlanner::safeAdd);
            } else {
                missingRawMaterials.add(planks);
            }
        }
    }

    private static int ceilDiv(int numerator, int denominator) {
        if (numerator <= 0) return 0;
        return 1 + (numerator - 1) / Math.max(1, denominator);
    }

    private static int safeMultiply(int left, int right) {
        long value = (long) left * right;
        return (int) Math.min(1_000_000L, Math.max(0L, value));
    }

    private static int safeAdd(int left, int right) {
        return (int) Math.min(1_000_000L, Math.max(0L, (long) left + right));
    }

    private record CraftRequirements(
        Map<String, Integer> craftsByRecipe,
        List<IngredientResolver.IngredientQuantity> missingRawMaterials
    ) {}

    private static final class InventorySupply {
        private final List<ItemStack> stacks = new ArrayList<>();

        private InventorySupply(SteveInventory inventory) {
            if (inventory == null) return;
            for (ItemStack stack : inventory.getContents()) {
                if (stack != null && !stack.isEmpty()) stacks.add(stack.copy());
            }
        }

        private int consume(net.minecraft.world.item.crafting.Ingredient ingredient, int requested) {
            if (ingredient == null || requested <= 0) return Math.max(0, requested);
            int remaining = requested;
            for (ItemStack stack : stacks) {
                if (remaining <= 0) break;
                if (!stack.isEmpty() && ingredient.test(stack)) {
                    int taken = Math.min(stack.getCount(), remaining);
                    stack.shrink(taken);
                    remaining -= taken;
                }
            }
            return remaining;
        }

        private int consumePlanks(int requested) {
            if (requested <= 0) return 0;
            int remaining = requested;
            for (ItemStack stack : stacks) {
                if (remaining <= 0) break;
                if (stack.isEmpty()) continue;
                Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                String id = key == null ? "" : key.toString();
                if (!id.endsWith("_planks")) continue;
                int taken = Math.min(stack.getCount(), remaining);
                stack.shrink(taken);
                remaining -= taken;
            }
            return remaining;
        }
    }

    private static String normalizeItemId(String itemName) {
        if (itemName == null) return "";
        String normalized = itemName.toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        return normalized.contains(":") ? normalized : "minecraft:" + normalized;
    }
}
