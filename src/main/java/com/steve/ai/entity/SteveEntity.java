package com.steve.ai.entity;

import com.steve.ai.SteveMod;
import com.steve.ai.action.ActionExecutor;
import com.steve.ai.autonomy.AutonomyController;
import com.steve.ai.autonomy.ReflexController;
import com.steve.ai.autonomy.life.LifeKeeper;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.inventory.SteveInventory;
import com.steve.ai.memory.SteveMemory;
import com.steve.ai.security.PermissionManager;
import com.steve.ai.security.SteveAccessProfile;
import com.steve.ai.security.MobilityPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class SteveEntity extends PathfinderMob {
    private static final EntityDataAccessor<String> STEVE_NAME = 
        SynchedEntityData.defineId(SteveEntity.class, EntityDataSerializers.STRING);

    private SteveMemory memory;
    private final SteveInventory inventory;
    private final SteveAccessProfile accessProfile;
    private ActionExecutor actionExecutor;
    private AutonomyController autonomyController;
    private ReflexController reflexes;
    private boolean unloading;
    private int tickCounter = 0;
    private long lastAutonomyGameTime = Long.MIN_VALUE;
    private boolean isFlying = false;
    private final InvulnerabilityScopes invulnerabilityScopes = new InvulnerabilityScopes();

    public SteveEntity(EntityType<? extends PathfinderMob> entityType, Level level) {
        super(entityType, level);
        this.memory = new SteveMemory(this);
        this.inventory = new SteveInventory(SteveConfig.INVENTORY_SLOTS.get());
        this.accessProfile = new SteveAccessProfile();
        this.actionExecutor = null;
        this.autonomyController = null;
        this.setCustomNameVisible(true);
        this.setCanPickUpLoot(true);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 20.0D)
            .add(Attributes.MOVEMENT_SPEED, 0.25D)
            .add(Attributes.ATTACK_DAMAGE, 8.0D)
            .add(Attributes.FOLLOW_RANGE, 48.0D);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(2, new RandomLookAroundGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(STEVE_NAME, "Steve");
    }

    @Override
    public void tick() {
        super.tick();
        tickAutonomyIfNeeded();
    }

    /**
     * The free block his feet are in. On mud or farmland, which are a little lower than a full block,
     * {@link #blockPosition()} is the ground itself.
     */
    public BlockPos feetPosition() {
        return BlockPos.containing(getX(), getY() + 0.2, getZ());
    }

    /**
     * Runs a full entity tick when the chunk is loaded but not entity-ticking.
     * Dedicated servers with no nearby player skip mob ticks; Steves must keep working.
     */
    public void ensureServerTick() {
        if (this.level().isClientSide() || !this.isAlive() || this.isRemoved()) {
            return;
        }
        if (lastAutonomyGameTime == this.level().getGameTime()) {
            return;
        }
        // Nothing stops him at the edge of the loaded world, and behind it he would freeze and be lost.
        if (!this.level().hasChunksAt(blockPosition().offset(-16, 0, -16), blockPosition().offset(16, 0, 16))) {
            return;
        }
        // As the level does it: his age has to go on, or half of all Steves would never start to swim.
        this.commonTick();
        this.tick();
    }

    private void tickAutonomyIfNeeded() {
        // A dying entity still ticks for a second; it must not go on working.
        if (this.level().isClientSide() || !this.isAlive()) {
            return;
        }
        long now = this.level().getGameTime();
        if (lastAutonomyGameTime == now) {
            return;
        }
        lastAutonomyGameTime = now;
        // A chunk can leave and come back without the join event that would list him again.
        if (SteveMod.getSteveManager().getSteve(getUUID()) == null) {
            SteveMod.getSteveManager().registerSteve(this);
        }
        tickCounter++;
        if (tickCounter % 20 == 0) {
            syncEquipmentToInventory();
        }
        if (getReflexes().tick()) {
            return;
        }
        getActionExecutor().tick();
        getAutonomyController().tick();
    }

    public void setSteveName(String name) {
        this.entityData.set(STEVE_NAME, name);
        this.setCustomName(Component.literal(name));
    }

    public String getSteveName() {
        return entityData.get(STEVE_NAME);
    }

    public SteveMemory getMemory() {
        return this.memory;
    }

    /** Returns the single inventory abstraction used by actions and persistence. */
    public SteveInventory getSteveInventory() {
        return inventory;
    }

    /**
     * Syncs the entity's equipment (main hand, off hand, armor) into the SteveInventory.
     * Called when the entity's equipment may have changed outside the inventory.
     */
    public void syncEquipmentToInventory() {
        inventory.setMainHandItem(this.getMainHandItem());
        inventory.setOffhandItem(this.getOffhandItem());
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.isArmor()) {
                inventory.setArmor(slot, this.getItemBySlot(slot));
            }
        }
    }

    /**
     * Syncs the SteveInventory's equipment back to the entity.
     * Called after the inventory has been modified (e.g., after crafting or equipping).
     */
    public void syncEquipmentFromInventory() {
        this.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, inventory.getMainHandItem());
        this.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, inventory.getOffhandItem());
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.isArmor()) {
                this.setItemSlot(slot, inventory.getArmor(slot));
            }
        }
    }

    /** Returns UUID-based ownership and sharing metadata. */
    public SteveAccessProfile getAccessProfile() {
        return accessProfile;
    }

    @Nullable
    public UUID getOwnerUuid() {
        return accessProfile.getOwnerUuid();
    }

    public void setOwnerUuid(UUID ownerUuid) {
        accessProfile.transferOwnership(ownerUuid);
    }

    public boolean canBeControlledBy(UUID playerUuid, boolean administrator) {
        return accessProfile.canControl(playerUuid, administrator);
    }

    public ActionExecutor getActionExecutor() {
        if (this.actionExecutor == null) {
            this.actionExecutor = new ActionExecutor(this);
        }
        return this.actionExecutor;
    }

    /** Returns the persistent goal-driven executive for this entity. */
    public AutonomyController getAutonomyController() {
        if (this.autonomyController == null) {
            this.autonomyController = new AutonomyController(this, getActionExecutor());
        }
        return this.autonomyController;
    }

    /** Returns the reactions that run before any plan. */
    public ReflexController getReflexes() {
        if (this.reflexes == null) {
            this.reflexes = new ReflexController(this);
        }
        return this.reflexes;
    }

    /** True while this Steve is being saved and unloaded, when his actions must not touch the world. */
    public boolean isUnloading() {
        return unloading;
    }

    /**
     * Resolves the player for controller-relative behavior without selecting unrelated nearby players.
     * Ownerless legacy Steves retain nearest-player fallback when no controller is available.
     */
    @Nullable
    public Player getPreferredPlayer() {
        if (!(level() instanceof ServerLevel serverLevel)) {
            return null;
        }
        UUID controllerUuid = actionExecutor == null ? null : actionExecutor.getControllingPlayerUuid();
        if (controllerUuid != null) {
            Player controller = serverLevel.getPlayerByUUID(controllerUuid);
            if (isUsablePlayer(controller)) {
                return controller;
            }
        }
        if (accessProfile.getOwnerUuid() != null) {
            Player owner = serverLevel.getPlayerByUUID(accessProfile.getOwnerUuid());
            return isUsablePlayer(owner) ? owner : null;
        }
        return serverLevel.players().stream()
            .filter(SteveEntity::isUsablePlayer)
            .min(java.util.Comparator.comparingDouble(this::distanceToSqr))
            .orElse(null);
    }

    private static boolean isUsablePlayer(@Nullable Player player) {
        return player != null && player.isAlive() && !player.isRemoved() && !player.isSpectator();
    }

    @Override
    public void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
        super.addAdditionalSaveData(output);
        CompoundTag tag = new CompoundTag();
        tag.putString("SteveName", getSteveName());
        if (autonomyController != null) {
            autonomyController.prepareForSave();
        }
        
        CompoundTag memoryTag = new CompoundTag();
        this.memory.saveToNBT(memoryTag);
        tag.put("Memory", memoryTag);
        tag.put("SteveInventory", inventory.save());
        tag.put("AccessProfile", accessProfile.save());
        output.store("SteveData", CompoundTag.CODEC, tag);
    }

    @Override
    public void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        CompoundTag tag = input.read("SteveData", CompoundTag.CODEC).orElse(new CompoundTag());
        if (tag.contains("SteveName")) {
            this.setSteveName(tag.getStringOr("SteveName", ""));
        }
        
        if (tag.contains("Memory")) {
            this.memory.loadFromNBT(tag.getCompoundOrEmpty("Memory"));
        }
        if (tag.contains("SteveInventory")) {
            inventory.load(tag.getCompoundOrEmpty("SteveInventory"));
            // SteveInventory is the persisted source of truth. Restore vanilla equipment now,
            // before the periodic entity-to-inventory sync can overwrite loaded tools/armor.
            syncEquipmentFromInventory();
        }
        if (tag.contains("AccessProfile")) {
            accessProfile.load(tag.getCompoundOrEmpty("AccessProfile"));
        }

        // Flight/build invulnerability are transient runtime scopes. Old saves may contain
        // vanilla NoGravity/Invulnerable flags written by previous versions, so explicitly
        // clear them instead of resurrecting an unsafe transient state after restart.
        this.isFlying = false;
        this.invulnerabilityScopes.clear();
        this.setNoGravity(false);
        this.setPermanentlyInvulnerable(false);
    }

    @Override
    protected void pickUpItem(ServerLevel level, ItemEntity itemEntity) {
        if (itemEntity == null || itemEntity.isRemoved()) {
            return;
        }
        // What he left behind on purpose stays there.
        if (itemEntity.getOwner() == this) {
            return;
        }
        ItemStack offered = itemEntity.getItem();
        int offeredCount = offered.getCount();
        ItemStack remainder = inventory.insert(offered);
        int accepted = offeredCount - remainder.getCount();
        if (accepted <= 0) {
            return;
        }

        onItemPickup(itemEntity);
        take(itemEntity, accepted);
        if (remainder.isEmpty()) {
            itemEntity.discard();
        } else {
            itemEntity.setItem(remainder);
        }
    }

    @Override
    public boolean canHoldItem(ItemStack stack) {
        return inventory.canInsert(stack);
    }

    @Override
    public boolean wantsToPickUp(ServerLevel level, ItemStack stack) {
        return inventory.canInsert(stack);
    }

    /**
     * Breaks one block on the server thread and commits its loot to the inventory exactly once.
     * Overflow remains in the world instead of being deleted or duplicated.
     *
     * <p>Applies per-block tool damage when a damageable tool is held in the main hand,
     * mirroring vanilla {@code ItemStack#mineBlock} behaviour. Broken tools are removed
     * from the main hand without duplication.</p>
     */
    public boolean breakBlockIntoInventory(BlockPos position) {
        return breakBlock(position, true);
    }

    /** @param collect false leaves what the block drops on the ground, where Steve does not pick it up again */
    public boolean breakBlock(BlockPos position, boolean collect) {
        if (!(level() instanceof ServerLevel serverLevel)
                || !serverLevel.getServer().isSameThread()
                || !serverLevel.isLoaded(position)
                || !blockPosition().closerThan(position, 5.0)
                || PermissionManager.getInstance().isProtected(serverLevel, position)) {
            return false;
        }
        BlockState state = serverLevel.getBlockState(position);
        if (state.isAir()) {
            return false;
        }
        BlockEntity blockEntity = serverLevel.getBlockEntity(position);
        ItemStack tool = getMainHandItem();
        // As for a player, stone broken without a pickaxe is lost.
        java.util.List<ItemStack> drops = state.requiresCorrectToolForDrops() && !tool.isCorrectToolForDrops(state)
            ? java.util.List.of() : Block.getDrops(state, serverLevel, position, blockEntity, this, tool);
        if (!serverLevel.destroyBlock(position, false, this)) {
            return false;
        }
        applyToolWear(state, tool);
        for (ItemStack drop : drops) {
            if (!collect) {
                leaveBehind(serverLevel, position, drop);
                continue;
            }
            ItemStack remainder = inventory.insert(drop);
            if (!remainder.isEmpty()) {
                Block.popResource(serverLevel, position, remainder);
            }
        }
        return true;
    }

    private void leaveBehind(ServerLevel level, BlockPos position, ItemStack stack) {
        if (stack.isEmpty()) return;
        ItemEntity item = new ItemEntity(level, position.getX() + 0.5, position.getY() + 0.25, position.getZ() + 0.5, stack);
        item.setDefaultPickUpDelay();
        item.setThrower(this);
        level.addFreshEntity(item);
    }

    /**
     * Applies one block of wear to the currently held tool when it is damageable.
     * Swaps broken tools out of the main hand atomically without dropping duplicates.
     * Operates on the entity's actual equipped stack, then syncs the change to the
     * SteveInventory equipment map.
     */
    private void applyToolWear(BlockState state, ItemStack tool) {
        if (tool.isEmpty() || !tool.isDamageableItem()) {
            return;
        }
        ItemStack entityHand = this.getMainHandItem();
        ItemStack target = entityHand.isDamageableItem() ? entityHand : tool;
        target.setDamageValue(target.getDamageValue() + 1);
        if (target.getDamageValue() >= target.getMaxDamage()) {
            target.shrink(1);
            if (target.isEmpty()) {
                setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                inventory.setMainHandItem(ItemStack.EMPTY);
            }
        } else {
            inventory.setMainHandItem(target.copy());
        }
    }

    @Override
    @Nullable
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
                                       EntitySpawnReason spawnType, @Nullable SpawnGroupData spawnData) {
        return super.finalizeSpawn(level, difficulty, spawnType, spawnData);
    }

    /**
     * Sends operational feedback only to identities explicitly associated with this Steve.
     * Controller is preferred, then owner, then explicitly authorized online players.
     * If nobody is available the message is logged; unrelated nearby players are never chosen.
     */
    public void sendFeedback(String message) {
        if (this.level().isClientSide() || message == null || message.isBlank()) return;
        if (!(level() instanceof ServerLevel serverLevel)) {
            SteveMod.LOGGER.info("Steve '{}' feedback: {}", getSteveName(), message);
            return;
        }

        UUID controllerUuid = actionExecutor == null ? null : actionExecutor.getControllingPlayerUuid();
        Player controller = controllerUuid == null ? null : serverLevel.getPlayerByUUID(controllerUuid);
        UUID ownerUuid = accessProfile.getOwnerUuid();
        Player owner = ownerUuid == null ? null : serverLevel.getPlayerByUUID(ownerUuid);
        java.util.Set<UUID> authorizedOnline = new java.util.LinkedHashSet<>();
        for (UUID authorizedUuid : accessProfile.getAuthorizedPlayers()) {
            Player authorized = serverLevel.getPlayerByUUID(authorizedUuid);
            if (isUsablePlayer(authorized)) {
                authorizedOnline.add(authorizedUuid);
            }
        }

        FeedbackRouter.Decision decision = FeedbackRouter.decide(
            FeedbackRouter.Scope.parse(SteveConfig.CHAT_FEEDBACK_SCOPE.get()),
            controllerUuid, isUsablePlayer(controller),
            ownerUuid, isUsablePlayer(owner),
            authorizedOnline);
        Component component = feedbackComponent(message);
        switch (decision.delivery()) {
            case BROADCAST -> broadcastMessage(message);
            case PLAYERS -> {
                boolean delivered = false;
                for (UUID recipientUuid : decision.recipients()) {
                    Player recipient = serverLevel.getPlayerByUUID(recipientUuid);
                    if (isUsablePlayer(recipient)) {
                        recipient.sendSystemMessage(component);
                        delivered = true;
                    }
                }
                if (!delivered) {
                    SteveMod.LOGGER.info("Steve '{}' feedback (recipients offline): {}",
                        getSteveName(), message);
                }
            }
            case LOG -> SteveMod.LOGGER.info("Steve '{}' feedback (no authorized player online): {}",
                getSteveName(), message);
        }
    }

    public void sendOwnerMessage(String message) {
        if (this.level().isClientSide() || message == null || message.isBlank()
                || !(level() instanceof ServerLevel serverLevel)) return;
        UUID ownerUuid = accessProfile.getOwnerUuid();
        Player owner = ownerUuid == null ? null : serverLevel.getPlayerByUUID(ownerUuid);
        if (isUsablePlayer(owner)) {
            owner.sendSystemMessage(feedbackComponent(message));
        } else {
            SteveMod.LOGGER.info("Steve '{}' owner message (owner offline/unset): {}",
                getSteveName(), message);
        }
    }

    /** Broadcast is intentionally explicit and must never be the default feedback path. */
    public void broadcastMessage(String message) {
        if (this.level().isClientSide() || message == null || message.isBlank()) return;
        Component component = feedbackComponent(message);
        this.level().players().forEach(player -> player.sendSystemMessage(component));
    }

    /** @deprecated Use {@link #sendFeedback(String)} for operational messages. */
    @Deprecated(forRemoval = false)
    public void sendChatMessage(String message) {
        sendFeedback(message);
    }

    private Component feedbackComponent(String message) {
        return Component.literal("<" + getSteveName() + "> " + message);
    }

    @Override
    public void remove(RemovalReason reason) {
        unloading = reason.shouldSave();
        if (autonomyController != null) {
            autonomyController.shutdown();
        }
        if (actionExecutor != null) {
            actionExecutor.shutdown();
        }
        super.remove(reason);
    }

    @Override
    public void die(DamageSource source) {
        // First of all, because vanilla would keep, damage or lose what he wears.
        boolean lives = !this.dead && !this.isRemoved();
        if (lives && dropInventoryContents() && level() instanceof ServerLevel serverLevel) {
            LifeKeeper.of(serverLevel.getServer()).recordDeath(this, serverLevel);
        }
        super.die(source);
    }

    /**
     * Atomically drains the custom inventory into item entities on the server thread.
     * Repeated calls are safe because a successful call leaves the inventory empty.
     *
     * @return true when the inventory was safely drained or was already empty
     */
    public boolean dropInventoryContents() {
        if (!(level() instanceof ServerLevel serverLevel) || !serverLevel.getServer().isSameThread()) {
            SteveMod.LOGGER.error("Refusing to drain Steve '{}' inventory outside the server thread",
                getSteveName());
            return false;
        }
        for (ItemStack stack : inventory.drainAll()) {
            spawnAtLocation(serverLevel, stack);
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = getItemBySlot(slot);
            if (stack.isEmpty()) continue;
            setItemSlot(slot, ItemStack.EMPTY);
            spawnAtLocation(serverLevel, stack);
        }
        syncEquipmentToInventory();
        return true;
    }

    public void setFlying(boolean flying) {
        boolean enabled = flying && MobilityPolicy.canFly(this);
        this.isFlying = enabled;
        this.setNoGravity(enabled);
    }

    public boolean isFlying() {
        return this.isFlying;
    }

    /**
     * Acquires a named invulnerability scope. Callers must release the same scope.
     * Flight state is independent and must not be used as a proxy for this.
     */
    public void acquireInvulnerability(String scope) {
        invulnerabilityScopes.acquire(scope);
    }

    public void releaseInvulnerability(String scope) {
        invulnerabilityScopes.release(scope);
    }

    public void clearInvulnerability() {
        invulnerabilityScopes.clear();
    }

    /**
     * Compatibility wrapper for the building invulnerability scope.
     */
    public void setInvulnerableBuilding(boolean invulnerable) {
        if (invulnerable) {
            invulnerabilityScopes.acquire(InvulnerabilityScopes.BUILDING);
        } else {
            invulnerabilityScopes.release(InvulnerabilityScopes.BUILDING);
        }
    }

    /** Clears vanilla post-damage invulnerability (used by runtime policy and tests). */
    public void clearInvulnerableTime() {
        this.setInvulnerableTime(0);
    }
    public boolean isBuildingInvulnerable() {
        return invulnerabilityScopes.contains(InvulnerabilityScopes.BUILDING);
    }

    @Override
    public boolean isInvulnerableTo(net.minecraft.server.level.ServerLevel level, DamageSource source) {
        return invulnerabilityScopes.isActive() || super.isInvulnerableTo(level, source);
    }

    /** Performs a policy-checked teleport without loading chunks or crossing protected regions. */
    public boolean teleportSafely(BlockPos destination) {
        if (!MobilityPolicy.isSafeTeleportDestination(this, destination)) {
            return false;
        }
        this.teleportTo(destination.getX() + 0.5, destination.getY(), destination.getZ() + 0.5);
        this.getNavigation().stop();
        return true;
    }

    @Override
    public void travel(net.minecraft.world.phys.Vec3 travelVector) {
        if (this.isFlying && !this.level().isClientSide()) {
            double motionY = this.getDeltaMovement().y;
            
            if (this.getNavigation().isInProgress()) {
                super.travel(travelVector);
                
                // But add ability to move vertically freely
                if (Math.abs(motionY) < 0.1) {
                    // Small upward force to prevent falling
                    this.setDeltaMovement(this.getDeltaMovement().add(0, 0.05, 0));
                }
            } else {
                super.travel(travelVector);
            }
        } else {
            super.travel(travelVector);
        }
    }

    @Override
    public boolean causeFallDamage(double distance, float damageMultiplier, DamageSource source) {
        // No fall damage when flying
        if (this.isFlying) {
            return false;
        }
        return super.causeFallDamage(distance, damageMultiplier, source);
    }
}
