package com.steve.ai.inventory;

import com.mojang.serialization.DataResult;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Persistent inventory for a Steve agent.
 *
 * <p>Provides main inventory slots plus equipment slots (armor, main hand, off hand).
 * All operations are non-destructive to caller-provided stacks: insertions return
 * the overflow, removals consume from existing stacks.</p>
 */
public final class SteveInventory {
    public static final int DATA_VERSION = 2;
    private static final int MAX_PERSISTED_SLOTS = 256;

    private NonNullList<ItemStack> contents;
    private final Map<EquipmentSlot, ItemStack> equipment;

    public SteveInventory(int slots) {
        if (slots <= 0 || slots > MAX_PERSISTED_SLOTS) {
            throw new IllegalArgumentException("Inventory slots must be between 1 and " + MAX_PERSISTED_SLOTS);
        }
        this.contents = NonNullList.withSize(slots, ItemStack.EMPTY);
        this.equipment = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            equipment.put(slot, ItemStack.EMPTY);
        }
    }

    public int getSlotCount() {
        return contents.size();
    }

    public List<ItemStack> getContents() {
        List<ItemStack> snapshot = new ArrayList<>();
        for (ItemStack stack : contents) {
            if (!stack.isEmpty()) {
                snapshot.add(stack.copy());
            }
        }
        return Collections.unmodifiableList(snapshot);
    }

    public ItemStack insert(ItemStack offered) {
        if (offered == null || offered.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack remainder = offered.copy();
        for (ItemStack existing : contents) {
            if (remainder.isEmpty()) {
                return ItemStack.EMPTY;
            }
            if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, remainder)) {
                int limit = Math.min(maxStack(existing), maxStack(remainder));
                int accepted = Math.min(limit - existing.getCount(), remainder.getCount());
                if (accepted > 0) {
                    existing.grow(accepted);
                    remainder.shrink(accepted);
                }
            }
        }
        for (int slot = 0; slot < contents.size() && !remainder.isEmpty(); slot++) {
            if (contents.get(slot).isEmpty()) {
                int accepted = Math.min(maxStack(remainder), remainder.getCount());
                ItemStack inserted = remainder.copy();
                inserted.setCount(accepted);
                contents.set(slot, inserted);
                remainder.shrink(accepted);
            }
        }
        return remainder.isEmpty() ? ItemStack.EMPTY : remainder;
    }

    public boolean canInsert(ItemStack offered) {
        if (offered == null || offered.isEmpty()) {
            return false;
        }
        for (ItemStack existing : contents) {
            if (existing.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(existing, offered)
                    && existing.getCount() < Math.min(maxStack(existing), maxStack(offered))) {
                return true;
            }
        }
        return false;
    }

    public int remove(Item item, int amount) {
        if (item == null || amount <= 0) {
            return 0;
        }
        int remaining = amount;
        for (int slot = 0; slot < contents.size() && remaining > 0; slot++) {
            ItemStack stack = contents.get(slot);
            if (!stack.is(item)) {
                continue;
            }
            int removed = Math.min(stack.getCount(), remaining);
            stack.shrink(removed);
            remaining -= removed;
            if (stack.isEmpty()) {
                contents.set(slot, ItemStack.EMPTY);
            }
        }
        return amount - remaining;
    }

    public int count(Item item) {
        int total = 0;
        for (ItemStack stack : contents) {
            if (stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    public List<ItemStack> drainAll() {
        List<ItemStack> drained = new ArrayList<>();
        for (int slot = 0; slot < contents.size(); slot++) {
            ItemStack stack = contents.get(slot);
            if (!stack.isEmpty()) {
                drained.add(stack.copy());
                contents.set(slot, ItemStack.EMPTY);
            }
        }
        return List.copyOf(drained);
    }

    public String summarize(int maxEntries) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be positive");
        }
        Map<String, SummaryEntry> aggregated = new TreeMap<>();
        for (ItemStack stack : contents) {
            if (stack.isEmpty()) {
                continue;
            }
            Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String displayId = "minecraft".equals(itemId.getNamespace())
                ? itemId.getPath()
                : itemId.toString();
            int durability = stack.isDamageableItem()
                ? Math.max(0, Math.round(100.0f * (stack.getMaxDamage() - stack.getDamageValue())
                    / stack.getMaxDamage()))
                : -1;
            aggregated.merge(displayId, new SummaryEntry(stack.getCount(), durability), SummaryEntry::merge);
        }
        if (aggregated.isEmpty()) {
            return "- empty";
        }
        StringBuilder summary = new StringBuilder();
        int emitted = 0;
        for (Map.Entry<String, SummaryEntry> entry : aggregated.entrySet()) {
            if (emitted >= maxEntries) {
                break;
            }
            SummaryEntry value = entry.getValue();
            summary.append("- ").append(entry.getKey()).append(": ").append(value.count);
            if (value.durabilityPercent >= 0) {
                summary.append(", durability ").append(value.durabilityPercent).append('%');
            }
            summary.append('\n');
            emitted++;
        }
        int omitted = aggregated.size() - emitted;
        if (omitted > 0) {
            summary.append("- ... ").append(omitted).append(" more item types\n");
        }
        return summary.toString().stripTrailing();
    }

    public String summarizeEquipment() {
        StringBuilder sb = new StringBuilder();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = equipment.get(slot);
            if (!stack.isEmpty()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(slot.getName()).append(": ").append(formatStack(stack));
            }
        }
        return sb.isEmpty() ? "empty" : sb.toString();
    }

    public String summarizeHand(EquipmentSlot slot) {
        ItemStack stack = equipment.get(slot);
        return stack.isEmpty() ? "empty" : formatStack(stack);
    }

    private static String formatStack(ItemStack stack) {
        if (stack.isEmpty()) return "empty";
        Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String displayId = "minecraft".equals(itemId.getNamespace()) ? itemId.getPath() : itemId.toString();
        if (!stack.isDamageableItem()) {
            return displayId + (stack.getCount() > 1 ? " x" + stack.getCount() : "");
        }
        int durability = Math.max(0, Math.round(100.0f * (stack.getMaxDamage() - stack.getDamageValue())
            / stack.getMaxDamage()));
        return displayId + ", durability " + durability + "%";
    }

    // ── Equipment management ──────────────────────────────────────────

    public ItemStack getEquippedItem(EquipmentSlot slot) {
        return equipment.getOrDefault(slot, ItemStack.EMPTY);
    }

    public void equip(EquipmentSlot slot, ItemStack stack) {
        if (stack == null) stack = ItemStack.EMPTY;
        equipment.put(slot, stack.copy());
    }

    public ItemStack swapEquipment(EquipmentSlot slot, ItemStack incoming) {
        if (incoming == null) incoming = ItemStack.EMPTY;
        ItemStack previous = equipment.getOrDefault(slot, ItemStack.EMPTY);
        equipment.put(slot, incoming.copy());
        return previous;
    }

    public ItemStack getMainHandItem() {
        return equipment.get(EquipmentSlot.MAINHAND);
    }

    public ItemStack getOffhandItem() {
        return equipment.get(EquipmentSlot.OFFHAND);
    }

    public void setMainHandItem(ItemStack stack) {
        equip(EquipmentSlot.MAINHAND, stack);
    }

    public void setOffhandItem(ItemStack stack) {
        equip(EquipmentSlot.OFFHAND, stack);
    }

    public ItemStack getArmor(EquipmentSlot slot) {
        if (!slot.isArmor()) {
            throw new IllegalArgumentException("Not an armor slot: " + slot);
        }
        return equipment.get(slot);
    }

    public void setArmor(EquipmentSlot slot, ItemStack stack) {
        if (!slot.isArmor()) {
            throw new IllegalArgumentException("Not an armor slot: " + slot);
        }
        equip(slot, stack);
    }

    // ── Tool selection ──────────────────────────────────────────────────

    /**
     * Finds the best tool in the inventory for the given item type.
     * Returns a copy of the tool, or null if none found.
     * Does NOT consume the tool.
     */
    public ItemStack findBestTool(Float requiredMiningSpeed, Predicate<ItemStack> toolPredicate) {
        ItemStack best = null;
        float bestSpeed = -1.0F;
        for (ItemStack stack : contents) {
            float speed = toolSpeed(stack);
            if (speed < 0.0F || !toolPredicate.test(stack)) {
                continue;
            }
            if (speed > bestSpeed) {
                bestSpeed = speed;
                best = stack;
            }
        }
        if (best != null && requiredMiningSpeed != null && bestSpeed < requiredMiningSpeed) {
            return null;
        }
        return best != null ? best.copy() : null;
    }

    /**
     * Returns the best available tool for mining the given block, or null if none.
     * Considers both main hand and inventory.
     */
    public ItemStack findBestToolForBlock(net.minecraft.world.level.block.Block block) {
        ItemStack mainHand = getMainHandItem();
        if (!mainHand.isEmpty() && isEffectiveTool(mainHand, block)) {
            return mainHand.copy();
        }
        return findBestTool(null, stack -> isEffectiveTool(stack, block));
    }

    /**
     * Equips the best tool from inventory into main hand, returning the previous item.
     * Returns null if no suitable tool found.
     */
    public ItemStack equipBestTool(net.minecraft.world.level.block.Block block) {
        ItemStack current = getMainHandItem();
        if (!current.isEmpty() && isEffectiveTool(current, block)) {
            return current.copy();
        }

        int bestSlot = -1;
        float bestSpeed = -1.0F;
        for (int slot = 0; slot < contents.size(); slot++) {
            ItemStack candidate = contents.get(slot);
            float speed = toolSpeed(candidate);
            if (speed < 0.0F || !isEffectiveTool(candidate, block)) {
                continue;
            }
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = slot;
            }
        }
        if (bestSlot < 0) {
            return null;
        }

        ItemStack previous = current.copy();
        ItemStack selected = contents.get(bestSlot).copy();
        contents.set(bestSlot, previous.isEmpty() ? ItemStack.EMPTY : previous.copy());
        setMainHandItem(selected);
        return previous;
    }

    /**
     * Puts the slowest suitable tool into the main hand, so that better ones are saved.
     *
     * @return false when no carried tool is suitable
     */
    public boolean holdSlowest(Predicate<ItemStack> suitable, net.minecraft.world.level.block.state.BlockState state) {
        ItemStack held = getMainHandItem();
        int bestSlot = -1;
        float bestSpeed = !held.isEmpty() && suitable.test(held) ? held.getDestroySpeed(state) : Float.MAX_VALUE;
        for (int slot = 0; slot < contents.size(); slot++) {
            ItemStack candidate = contents.get(slot);
            if (candidate.isEmpty() || !suitable.test(candidate)) continue;
            if (candidate.getDestroySpeed(state) < bestSpeed) {
                bestSpeed = candidate.getDestroySpeed(state);
                bestSlot = slot;
            }
        }
        if (bestSlot >= 0) {
            ItemStack selected = contents.get(bestSlot).copy();
            contents.set(bestSlot, held.isEmpty() ? ItemStack.EMPTY : held.copy());
            setMainHandItem(selected);
        }
        return bestSpeed != Float.MAX_VALUE;
    }

    /**
     * Reverses a temporary main-hand swap without creating or losing a stack.
     *
     * @param previousMainHand snapshot returned by {@link #equipBestTool}
     * @return true when the inverse swap was committed
     */
    public boolean restoreMainHand(ItemStack previousMainHand) {
        ItemStack previous = previousMainHand == null ? ItemStack.EMPTY : previousMainHand;
        ItemStack current = getMainHandItem().copy();
        if (ItemStack.matches(current, previous)) {
            return true;
        }

        int restoreSlot = -1;
        for (int slot = 0; slot < contents.size(); slot++) {
            ItemStack candidate = contents.get(slot);
            if (previous.isEmpty() ? candidate.isEmpty() : ItemStack.matches(candidate, previous)) {
                restoreSlot = slot;
                break;
            }
        }
        if (restoreSlot < 0) {
            return false;
        }

        contents.set(restoreSlot, current.isEmpty() ? ItemStack.EMPTY : current);
        setMainHandItem(previous);
        return true;
    }

    /**
     * Checks if a tool needs replacement (below 10% durability).
     */
    public boolean needsReplacement(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
            return false;
        }
        return (double) (stack.getMaxDamage() - stack.getDamageValue()) < stack.getMaxDamage() * 0.1;
    }

    /**
     * Checks if the currently equipped tool is broken.
     */
    public boolean isEquippedToolBroken() {
        ItemStack mainHand = getMainHandItem();
        return !mainHand.isEmpty() && mainHand.isDamageableItem()
            && mainHand.getDamageValue() >= mainHand.getMaxDamage();
    }

    // ── Transfer operations ─────────────────────────────────────────────

    /**
     * Attempts to give items to the inventory. Returns the overflow.
     */
    public ItemStack give(ItemStack stack) {
        return insert(stack);
    }

    /**
     * Attempts to deposit items into the inventory from an external source.
     * Returns the remainder that could not be deposited.
     */
    public ItemStack deposit(ItemStack stack) {
        return insert(stack);
    }

    /**
     * Withdraws up to `amount` of the given item from the inventory.
     * Returns the withdrawn items, or empty if not enough.
     */
    public ItemStack withdraw(Item item, int amount) {
        if (item == null || amount <= 0) return ItemStack.EMPTY;

        // One ItemStack cannot represent a mixture of differently tagged/damaged variants.
        // Select a homogeneous group large enough and move the actual metadata intact.
        ItemStack prototype = ItemStack.EMPTY;
        for (ItemStack candidate : contents) {
            if (!candidate.is(item)) continue;
            int matching = contents.stream()
                .filter(stack -> ItemStack.isSameItemSameComponents(candidate, stack))
                .mapToInt(ItemStack::getCount).sum();
            if (matching >= amount) {
                prototype = candidate.copy();
                break;
            }
        }
        if (prototype.isEmpty()) return ItemStack.EMPTY;

        int remaining = amount;
        for (int slot = 0; slot < contents.size() && remaining > 0; slot++) {
            ItemStack stack = contents.get(slot);
            if (!ItemStack.isSameItemSameComponents(prototype, stack)) continue;
            int take = Math.min(remaining, stack.getCount());
            stack.shrink(take);
            remaining -= take;
            if (stack.isEmpty()) contents.set(slot, ItemStack.EMPTY);
        }
        if (remaining > 0) return ItemStack.EMPTY;
        prototype.setCount(amount);
        return prototype;
    }

    /**
     * Withdraws a specific ItemStack from the inventory.
     * Returns the withdrawn items, or empty if not available.
     */
    public ItemStack withdraw(ItemStack stack, int amount) {
        if (stack == null || stack.isEmpty() || amount <= 0) {
            return ItemStack.EMPTY;
        }
        return withdraw(stack.getItem(), Math.min(amount, stack.getCount()));
    }

    /**
     * Drops items from the inventory at the given position.
     * Returns the items that were actually dropped.
     */
    public List<ItemStack> drop(Item item, int amount) {
        if (item == null || amount <= 0) return List.of();
        List<ItemStack> dropped = new ArrayList<>();
        int remaining = amount;
        for (int slot = 0; slot < contents.size() && remaining > 0; slot++) {
            ItemStack stack = contents.get(slot);
            if (!stack.is(item)) continue;
            int take = Math.min(remaining, stack.getCount());
            ItemStack fragment = stack.copy();
            fragment.setCount(take);
            dropped.add(fragment);
            stack.shrink(take);
            remaining -= take;
            if (stack.isEmpty()) contents.set(slot, ItemStack.EMPTY);
        }
        return List.copyOf(dropped);
    }

    /**
     * Consumes one item from the inventory (e.g., food).
     * Returns true if an item was consumed.
     */
    public boolean consume(Item item) {
        return remove(item, 1) > 0;
    }

    /**
     * Consumes one of the given ItemStack from the inventory.
     * Returns true if consumed.
     */
    public boolean consume(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return consume(stack.getItem());
    }

    // ── Persistence ─────────────────────────────────────────────────────

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("DataVersion", DATA_VERSION);
        tag.putInt("Size", contents.size());

        TagValueOutput itemOutput = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
        ContainerHelper.saveAllItems(itemOutput, contents);
        tag.merge(itemOutput.buildResult());

        CompoundTag equipmentTag = new CompoundTag();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = equipment.get(slot);
            if (!stack.isEmpty()) {
                DataResult<Tag> encoded = ItemStack.OPTIONAL_CODEC.encodeStart(NbtOps.INSTANCE, stack);
                encoded.result().ifPresent(stackTag -> equipmentTag.put(slot.getName(), stackTag));
            }
        }
        tag.put("Equipment", equipmentTag);
        return tag;
    }

    public void load(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return;
        }
        int savedSize = tag.contains("Size") ? tag.getIntOr("Size", 0) : contents.size();
        int targetSize = Math.max(contents.size(), Math.min(MAX_PERSISTED_SLOTS, savedSize));
        NonNullList<ItemStack> restored = NonNullList.withSize(targetSize, ItemStack.EMPTY);
        ValueInput itemInput = TagValueInput.create(ProblemReporter.DISCARDING,
            net.minecraft.core.RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY), tag);
        ContainerHelper.loadAllItems(itemInput, restored);
        contents = restored;

        for (EquipmentSlot slot : EquipmentSlot.values()) {
            equipment.put(slot, ItemStack.EMPTY);
        }

        if (tag.contains("Equipment")) {
            CompoundTag equipmentTag = tag.getCompoundOrEmpty("Equipment");
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (equipmentTag.contains(slot.getName())) {
                    Tag stackTag = equipmentTag.get(slot.getName());
                    if (stackTag != null) {
                        DataResult<ItemStack> decoded = ItemStack.OPTIONAL_CODEC.parse(NbtOps.INSTANCE, stackTag);
                        ItemStack stack = decoded.result().orElse(ItemStack.EMPTY);
                        if (!stack.isEmpty()) {
                            equipment.put(slot, stack);
                        }
                    }
                }
            }
        }
    }

    // ── Tool helpers ────────────────────────────────────────────────────

    private static boolean isEffectiveTool(ItemStack stack, net.minecraft.world.level.block.Block block) {
        if (stack.isEmpty()) return false;
        if (stack.get(DataComponents.TOOL) == null) return toolLike(stack);
        // A wooden pickaxe breaks iron ore as well, but gets nothing out of it.
        if (block.defaultBlockState().requiresCorrectToolForDrops()) {
            return stack.isCorrectToolForDrops(block.defaultBlockState());
        }
        return stack.getDestroySpeed(block.defaultBlockState()) > 1.0f;
    }

    /** Vanilla-like defaults for unit-test JVMs where registry components are not initialized. */
    private static int maxStack(ItemStack stack) {
        Integer limit = stack.getComponents().get(DataComponents.MAX_STACK_SIZE);
        return limit == null ? 64 : limit;
    }

    private static String itemPath(ItemStack stack) {
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id == null ? "" : id.getPath();
    }

    private static boolean toolLike(ItemStack stack) {
        String path = itemPath(stack);
        return path.contains("pickaxe") || path.contains("axe") || path.contains("shovel")
            || path.contains("hoe") || path.contains("shears");
    }

    private static float toolSpeed(ItemStack stack) {
        Tool tool = stack.get(DataComponents.TOOL);
        return tool != null ? tool.defaultMiningSpeed() : (toolLike(stack) ? 2.0F : -1.0F);
    }

    private static EquipmentSlot armorSlot(ItemStack stack) {
        Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable != null) {
            return equippable.slot();
        }
        String path = itemPath(stack);
        if (path.endsWith("helmet") || path.endsWith("hood")) return EquipmentSlot.HEAD;
        if (path.endsWith("chestplate") || path.endsWith("tunic")) return EquipmentSlot.CHEST;
        if (path.endsWith("leggings")) return EquipmentSlot.LEGS;
        if (path.endsWith("boots")) return EquipmentSlot.FEET;
        return null;
    }

    /** Sums a stack's attribute modifiers for the given slot (26.3 component-based equipment). */
    private static double attributeValue(ItemStack stack, EquipmentSlot slot, Holder<Attribute> attribute) {
        if (stack.getComponents().get(DataComponents.ATTRIBUTE_MODIFIERS) == null) {
            String path = itemPath(stack);
            if (attribute == Attributes.ATTACK_DAMAGE) {
                double material = path.contains("diamond") ? 3.0D
                    : path.contains("iron") ? 2.0D : path.contains("stone") ? 1.0D : 0.0D;
                if (path.contains("sword")) return 4.0D + material;
                if (path.contains("axe")) return 3.0D + material;
                if (path.contains("pickaxe")) return 2.0D + material;
                return 0.0D;
            }
            if (attribute == Attributes.ARMOR) {
                if (path.contains("diamond")) return 3.0D;
                if (path.contains("iron")) return 2.0D;
                if (path.contains("chainmail")) return 2.0D;
                if (path.contains("leather")) return 1.0D;
            }
            return 0.0D;
        }
        double[] total = {0.0D};
        stack.forEachModifier(slot, (holder, modifier) -> {
            if (holder.value() == attribute.value()) {
                total[0] += modifier.amount();
            }
        });
        return total[0];
    }

    /** Swaps a carried weapon into the main hand only if it hits harder than what is held now. */
    public ItemStack equipBestWeapon() {
        ItemStack best = null;
        double bestScore = attributeValue(getMainHandItem(), EquipmentSlot.MAINHAND, Attributes.ATTACK_DAMAGE);
        int bestSlot = -1;
        for (int i = 0; i < contents.size(); i++) {
            ItemStack stack = contents.get(i);
            if (stack.isEmpty()) {
                continue;
            }
            double score = attributeValue(stack, EquipmentSlot.MAINHAND, Attributes.ATTACK_DAMAGE);
            if (score > bestScore) {
                bestScore = score;
                best = stack;
                bestSlot = i;
            }
        }
        if (best != null) {
            ItemStack previous = getMainHandItem();
            setMainHandItem(best.copy());
            contents.set(bestSlot, previous.isEmpty() ? ItemStack.EMPTY : previous.copy());
            return previous;
        }
        return null;
    }

    public void equipBestArmor() {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack currentArmor = getArmor(slot);
            double currentDefense = currentArmor.isEmpty()
                ? -1.0D : attributeValue(currentArmor, slot, Attributes.ARMOR);

            ItemStack best = null;
            double bestDefense = currentDefense;
            int bestIndex = -1;

            for (int i = 0; i < contents.size(); i++) {
                ItemStack stack = contents.get(i);
                if (stack.isEmpty() || armorSlot(stack) != slot) {
                    continue;
                }
                double defense = attributeValue(stack, slot, Attributes.ARMOR);
                if (defense > bestDefense) {
                    bestDefense = defense;
                    best = stack;
                    bestIndex = i;
                }
            }

            if (best != null) {
                ItemStack previous = currentArmor;
                setArmor(slot, best.copy());
                contents.set(bestIndex, previous.isEmpty() ? ItemStack.EMPTY : previous.copy());
            }
        }
    }

    private record SummaryEntry(int count, int durabilityPercent) {
        private SummaryEntry merge(SummaryEntry other) {
            int lowestDurability;
            if (durabilityPercent < 0) {
                lowestDurability = other.durabilityPercent;
            } else if (other.durabilityPercent < 0) {
                lowestDurability = durabilityPercent;
            } else {
                lowestDurability = Math.min(durabilityPercent, other.durabilityPercent);
            }
            return new SummaryEntry(count + other.count, lowestDurability);
        }
    }
}
