package com.steve.ai.autonomy.skills;

import com.steve.ai.SteveMod;
import com.steve.ai.config.SteveConfig;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** The skill book that all Steves of a server share, stored with the world. */
public final class ServerSkills extends SavedData {
    private static final SavedDataType<ServerSkills> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(SteveMod.MODID, "skills"), ServerSkills::new,
        CompoundTag.CODEC.xmap(ServerSkills::load, skills -> skills.book.save()),
        DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final SkillBook book = new SkillBook(SteveConfig.MAX_SKILLS.get());

    /** Marked as changed, because every caller reads it to use or to record a skill. */
    public static SkillBook of(MinecraftServer server) {
        ServerSkills skills = server.getDataStorage().computeIfAbsent(TYPE);
        skills.setDirty();
        return skills.book;
    }

    private static ServerSkills load(CompoundTag tag) {
        ServerSkills skills = new ServerSkills();
        skills.book.load(tag);
        return skills;
    }
}
