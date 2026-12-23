package com.steve.ai.action.actions;

import com.steve.ai.action.ActionResult;
import com.steve.ai.action.Task;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.inventory.SteveInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.steve.ai.security.PermissionManager;

import java.util.List;
import java.util.Optional;

/**
 * Smelts items in a furnace using the actual server-side furnace block entity.
 *
 * <p>Resolves the smelting recipe by the requested output item (e.g. {@code iron_ingot}),
 * consumes input items from the Steve inventory only when the furnace accepts them,
 * stacks fuel additively, and waits tick-by-tick for the server furnace to cook. Result
 * stacks are pulled into the inventory without spawning slots in mid-air.</p>
 *
 * <p>Threading: every state transition happens on the server thread. No {@code Thread.sleep}
 * is used; polling is bounded by {@link #MAX_TICKS}.</p>
 */
public class SmeltItemAction extends BaseAction {
    private String itemName;
    private int quantity;
    private int ticksRunning;
    private int smelted;
    private static final int MAX_TICKS = 12_000; // 10 minutes
    private static final int TICKS_PER_CHECK = 60;
    private BlockPos furnacePos;
    private boolean furnacePrepared;
    private boolean placedHere;

    private static final int SLOT_INPUT = 0;
    private static final int SLOT_FUEL = 1;
    private static final int SLOT_OUTPUT = 2;

    public SmeltItemAction(SteveEntity steve, Task task) {
        super(steve, task);
    }

    @Override
    protected void onStart() {
        itemName = task.getStringParameter("item");
        quantity = task.getIntParameter("quantity", 1);
        ticksRunning = 0;
        smelted = 0;
        furnacePos = null;
        furnacePrepared = false;

        if (itemName == null || itemName.isBlank()) {
            result = ActionResult.failure(ActionResult.ERROR_VALIDATION,
                "Missing item parameter").build();
            return;
        }

        if (!(steve.level() instanceof ServerLevel serverLevel)) {
            result = ActionResult.failure(ActionResult.ERROR_VALIDATION,
                "Must be on server side").build();
            return;
        }

        Item targetItem = parseItem(itemName);
        if (targetItem == Items.AIR) {
            result = ActionResult.failure(ActionResult.ERROR_VALIDATION,
                "Unknown item: " + itemName).build();
            return;
        }

        furnacePos = findNearbyFurnace(serverLevel);
        if (furnacePos == null && steve.getSteveInventory().count(Items.FURNACE) > 0) {
            furnacePos = placeFurnace(serverLevel);
            placedHere = furnacePos != null;
        }

        if (furnacePos == null) {
            result = ActionResult.failure(ActionResult.ERROR_RESOURCE,
                "No furnace available. I need a furnace to smelt items.")
                .retryable(true)
                .observation("missing_item", "furnace")
                .observation("missing_quantity", 1)
                .build();
            return;
        }

        steve.sendChatMessage("I'll smelt " + quantity + " " + itemName + " in a furnace.");
    }

    @Override
    protected void onTick() {
        ticksRunning++;
        if (ticksRunning > MAX_TICKS) {
            result = ActionResult.failure(ActionResult.ERROR_TIMEOUT, "Smelting timeout").build();
            return;
        }

        if (smelted >= quantity) {
            result = ActionResult.success("Smelted " + smelted + " " + itemName).build();
            return;
        }

        if (!(steve.level() instanceof ServerLevel serverLevel)) {
            result = ActionResult.failure(ActionResult.ERROR_UNKNOWN, "Server level required").build();
            return;
        }

        BlockEntity be = serverLevel.getBlockEntity(furnacePos);
        if (!(be instanceof AbstractFurnaceBlockEntity furnace)) {
            result = ActionResult.failure(ActionResult.ERROR_ENTITY_GONE,
                "Furnace not found at " + furnacePos).build();
            return;
        }

        Item targetItem = parseItem(itemName);
        ItemStack outputStack = furnace.getItem(SLOT_OUTPUT);
        if (!outputStack.isEmpty()) {
            if (!outputStack.is(targetItem)) {
                result = ActionResult.failure(ActionResult.ERROR_BLOCKED,
                    "Furnace output contains " + outputStack.getHoverName().getString()
                        + " instead of " + itemName)
                    .retryable(true).requiresReplanning(true)
                    .observation("blocking_output", BuiltInRegistries.ITEM.getKey(outputStack.getItem()).toString())
                    .build();
                return;
            }
            int taken = Math.min(outputStack.getCount(), quantity - smelted);
            ItemStack retrieved = outputStack.copy();
            retrieved.setCount(taken);
            outputStack.shrink(taken);
            furnace.setChanged();
            ItemStack remainder = steve.getSteveInventory().insert(retrieved);
            int inserted = taken - (remainder.isEmpty() ? 0 : remainder.getCount());
            smelted += inserted;
            if (!remainder.isEmpty()) {
                furnace.setItem(SLOT_OUTPUT, remainder);
                result = ActionResult.failure(ActionResult.ERROR_INVENTORY_FULL,
                    "Inventory filled while retrieving smelted output")
                    .partialSuccess(smelted > 0).retryable(true).build();
                return;
            }
            furnacePrepared = false; // re-check whether more items are queued
            return;
        }

        if (!furnacePrepared) {
            ItemStack existingInput = furnace.getItem(SLOT_INPUT);
            if (!existingInput.isEmpty()) {
                if (!inputSmeltsTo(serverLevel, existingInput, targetItem)) {
                    result = ActionResult.failure(ActionResult.ERROR_BLOCKED,
                        "Furnace contains incompatible input")
                        .retryable(true).requiresReplanning(true)
                        .observation("blocking_input",
                            BuiltInRegistries.ITEM.getKey(existingInput.getItem()).toString())
                        .build();
                    return;
                }
            } else {
                int queued = queueInput(serverLevel, furnace);
                if (queued <= 0 && smelted < quantity) {
                    result = ActionResult.failure(ActionResult.ERROR_RESOURCE,
                        "I don't have any ingredient that smelts into " + itemName)
                        .retryable(true)
                        .observation("missing_item", findInputName(serverLevel))
                        .observation("missing_quantity", Math.max(1, quantity - smelted))
                        .build();
                    return;
                }
            }
            queueFuel(furnace);
            if (furnace.getItem(SLOT_FUEL).isEmpty()) {
                result = ActionResult.failure(ActionResult.ERROR_RESOURCE,
                    "No fuel available for smelting")
                    .retryable(true)
                    .observation("missing_item", "coal")
                    .observation("missing_quantity", 1)
                    .build();
                return;
            }
            furnacePrepared = true;
            furnace.setChanged();
            return;
        }

        var furnaceState = serverLevel.getBlockState(furnacePos);
        boolean isLit = furnaceState.hasProperty(BlockStateProperties.LIT)
            && furnaceState.getValue(BlockStateProperties.LIT);
        if (!isLit && furnace.getItem(SLOT_FUEL).isEmpty()) {
            queueFuel(furnace);
            if (furnace.getItem(SLOT_FUEL).isEmpty()) {
                result = ActionResult.failure(ActionResult.ERROR_RESOURCE,
                    "Smelting stopped because fuel ran out")
                    .retryable(true).partialSuccess(smelted > 0)
                    .observation("missing_item", "coal")
                    .observation("missing_quantity", 1).build();
                return;
            }
            furnace.setChanged();
        }

        if (ticksRunning % TICKS_PER_CHECK == 0) {
            steve.sendChatMessage("Smelting " + itemName + ": " + smelted + "/" + quantity);
        }
    }

    @Override
    protected void onCancel() {
        steve.getNavigation().stop();
    }

    /** On his own Steve wanders on and may not come back, so he takes his furnace along. */
    @Override
    protected void onFinish() {
        if (!placedHere || steve.isUnloading() || !steve.isAlive() || !steve.getAutonomyController().isSelfDirected()
                || !(steve.level() instanceof ServerLevel level)
                || !(level.getBlockEntity(furnacePos) instanceof AbstractFurnaceBlockEntity furnace)) return;
        for (int slot = 0; slot < furnace.getContainerSize(); slot++) {
            furnace.setItem(slot, steve.getSteveInventory().insert(furnace.getItem(slot)));
        }
        holdPickaxe(Blocks.FURNACE.defaultBlockState());
        steve.breakBlockIntoInventory(furnacePos);
    }

    @Override
    public String getDescription() {
        return "Smelt " + quantity + " " + itemName + " (" + smelted + ")";
    }

    /**
     * Queues one stack of the smelting input that produces the requested output item.
     * Returns the number of items queued, or 0 if no ingredient is available.
     */
    private int queueInput(ServerLevel serverLevel, AbstractFurnaceBlockEntity furnace) {
        Item targetItem = parseItem(itemName);
        AbstractCookingRecipe recipe = findCookingRecipeWithAvailableInput(serverLevel, targetItem);
        if (recipe == null) {
            return 0;
        }
        Ingredient input = com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe).isEmpty() ? null : com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe).get(0);
        if (input == null) {
            return 0;
        }
        SteveInventory inventory = steve.getSteveInventory();
        int available = 0;
        Item chosenInput = null;
        for (ItemStack candidate : inventory.getContents()) {
            if (input.test(candidate)) {
                available += candidate.getCount();
                chosenInput = candidate.getItem();
            }
        }
        if (available <= 0 || chosenInput == null) {
            return 0;
        }
        int toQueue = Math.min(Math.min(available, 64), Math.max(0, quantity - smelted));
        if (toQueue <= 0) {
            return 0;
        }
        int removed = inventory.remove(chosenInput, toQueue);
        if (removed <= 0) {
            return 0;
        }
        ItemStack existing = furnace.getItem(SLOT_INPUT);
        if (existing.isEmpty()) {
            furnace.setItem(SLOT_INPUT, new ItemStack(chosenInput, removed));
        } else if (existing.getItem() == chosenInput) {
            existing.grow(removed);
        } else {
            inventory.insert(new ItemStack(chosenInput, removed));
            return 0;
        }
        return removed;
    }

    /**
     * Refills the fuel slot additively without destroying the existing fuel item.
     */
    private void queueFuel(AbstractFurnaceBlockEntity furnace) {
        ItemStack currentFuel = furnace.getItem(SLOT_FUEL);
        if (!currentFuel.isEmpty()) {
            return;
        }
        SteveInventory inv = steve.getSteveInventory();
        Item fuel = chooseFuel(inv);
        if (fuel == null) {
            return;
        }
        int available = inv.count(fuel);
        int toUse = Math.min(Math.max(1, available / 8), 16);
        if (toUse <= 0) {
            return;
        }
        int removed = inv.remove(fuel, toUse);
        if (removed <= 0) {
            return;
        }
        furnace.setItem(SLOT_FUEL, new ItemStack(fuel, removed));
    }

    private Item chooseFuel(SteveInventory inv) {
        if (inv.count(Items.COAL) > 0) return Items.COAL;
        if (inv.count(Items.CHARCOAL) > 0) return Items.CHARCOAL;
        return firstCarried(inv, ItemTags.PLANKS)
            .or(() -> inv.count(Items.STICK) > 0 ? Optional.of(Items.STICK) : Optional.empty())
            .or(() -> firstCarried(inv, ItemTags.LOGS_THAT_BURN)).orElse(null);
    }

    private static Optional<Item> firstCarried(SteveInventory inv, TagKey<Item> kind) {
        return inv.getContents().stream().filter(stack -> stack.is(kind)).map(ItemStack::getItem).findFirst();
    }

    private BlockPos findNearbyFurnace(ServerLevel level) {
        BlockPos stevePos = steve.blockPosition();
        for (int x = -4; x <= 4; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -4; z <= 4; z++) {
                    BlockPos pos = stevePos.offset(x, y, z);
                    if (level.getBlockEntity(pos) instanceof AbstractFurnaceBlockEntity) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private BlockPos placeFurnace(ServerLevel level) {
        BlockPos stevePos = steve.blockPosition();
        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -2; z <= 2; z++) {
                    BlockPos pos = stevePos.offset(x, y, z);
                    if (pos.equals(stevePos) || pos.equals(stevePos.above())) continue;
                    if (level.getBlockState(pos).isAir()
                            && level.getBlockState(pos.below()).isSolidRender()) {
                        if (PermissionManager.getInstance().isProtected(level, pos)) {
                            continue;
                        }
                        if (level.setBlock(pos, Blocks.FURNACE.defaultBlockState(), 3)) {
                            steve.getSteveInventory().remove(Items.FURNACE, 1);
                            return pos;
                        }
                    }
                }
            }
        }
        return steve.getAutonomyController().isSelfDirected() ? placeInNiche(level) : null;
    }

    /** In a narrow tunnel the furnace goes into the wall. */
    private BlockPos placeInNiche(ServerLevel level) {
        for (BlockPos center : List.of(steve.blockPosition(), steve.blockPosition().above())) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos niche = center.relative(direction);
                var wall = level.getBlockState(niche);
                if (!wall.isAir()) {
                    if (!steve.getAutonomyController().mayDig(niche)) continue;
                    holdPickaxe(wall);
                    if (!steve.breakBlockIntoInventory(niche)) continue;
                }
                if (level.setBlock(niche, Blocks.FURNACE.defaultBlockState(), 3)) {
                    steve.getSteveInventory().remove(Items.FURNACE, 1);
                    return niche;
                }
            }
        }
        return null;
    }

    private void holdPickaxe(BlockState state) {
        steve.syncEquipmentToInventory();
        steve.getSteveInventory().holdSlowest(stack -> stack.isCorrectToolForDrops(state), state);
        steve.syncEquipmentFromInventory();
    }

    private AbstractCookingRecipe findCookingRecipeWithAvailableInput(ServerLevel level, Item outputItem) {
        for (var holder : com.steve.ai.crafting.ModernRecipes.allRecipes(level.getServer())) {
            if (!(holder.value() instanceof SmeltingRecipe candidate)) continue;
            ItemStack output = com.steve.ai.crafting.ModernRecipes.resultOf(candidate);
            if (output.isEmpty() || !output.is(outputItem) || com.steve.ai.crafting.ModernRecipes.ingredientsOf(candidate).isEmpty()) continue;
            Ingredient ingredient = com.steve.ai.crafting.ModernRecipes.ingredientsOf(candidate).get(0);
            if (steve.getSteveInventory().getContents().stream().anyMatch(ingredient::test)) {
                return candidate;
            }
        }
        return null;
    }

    private boolean inputSmeltsTo(ServerLevel level, ItemStack input, Item outputItem) {
        for (var holder : com.steve.ai.crafting.ModernRecipes.allRecipes(level.getServer())) {
            if (!(holder.value() instanceof SmeltingRecipe candidate)) continue;
            if (com.steve.ai.crafting.ModernRecipes.ingredientsOf(candidate).isEmpty()
                    || !com.steve.ai.crafting.ModernRecipes.ingredientsOf(candidate).get(0).test(input)) continue;
            ItemStack output = com.steve.ai.crafting.ModernRecipes.resultOf(candidate);
            if (!output.isEmpty() && output.is(outputItem)) return true;
        }
        return false;
    }

    private AbstractCookingRecipe findCookingRecipeByOutput(ServerLevel level, Item outputItem) {
        ItemStack expected = new ItemStack(outputItem);
        for (var holder : com.steve.ai.crafting.ModernRecipes.allRecipes(level.getServer())) {
            if (!(holder.value() instanceof SmeltingRecipe candidate)) continue;
            try {
                ItemStack candidateResult = com.steve.ai.crafting.ModernRecipes.resultOf(candidate);
                if (!candidateResult.isEmpty() && ItemStack.isSameItemSameComponents(candidateResult, expected)) {
                    return candidate;
                }
            } catch (Throwable ignored) {
                continue;
            }
        }
        return null;
    }

    private String findInputName(ServerLevel level) {
        AbstractCookingRecipe recipe = findCookingRecipeWithAvailableInput(level, parseItem(itemName));
        if (recipe == null) recipe = findCookingRecipeByOutput(level, parseItem(itemName));
        if (recipe == null || com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe).isEmpty()) return "smelting_input";
        java.util.List<ItemStack> items = com.steve.ai.crafting.ModernRecipes.itemsOf(com.steve.ai.crafting.ModernRecipes.ingredientsOf(recipe).get(0));
        if (items.isEmpty()) return "smelting_input";
        Identifier id = BuiltInRegistries.ITEM.getKey(items.get(0).getItem());
        return id == null ? "smelting_input" : id.toString();
    }

    private Item parseItem(String name) {
        if (name == null || name.isBlank()) return Items.AIR;
        name = name.toLowerCase().replace(" ", "_");
        if (!name.contains(":")) {
            name = "minecraft:" + name;
        }
        Identifier rl = Identifier.tryParse(name);
        return rl != null ? com.steve.ai.util.ModApi.item(rl) : Items.AIR;
    }
}
