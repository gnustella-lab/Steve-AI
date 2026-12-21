package com.steve.ai.client;

import com.steve.ai.entity.SteveEntity;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;

/** Loader-neutral client setup: renderers and HUD layer shared by Forge and NeoForge. */
public final class ClientSetup {

    private static final Identifier STEVE_TEXTURE =
        Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");

    private ClientSetup() {
    }

    public static EntityRenderer<SteveEntity, AvatarRenderState> createSteveRenderer(
            EntityRendererProvider.Context context) {
        return new HumanoidMobRenderer<SteveEntity, AvatarRenderState, PlayerModel>(
            context,
            new PlayerModel(context.bakeLayer(ModelLayers.PLAYER), false),
            0.5F
        ) {
            @Override
            public AvatarRenderState createRenderState() {
                return new AvatarRenderState();
            }

            @Override
            public Identifier getTextureLocation(AvatarRenderState state) {
                return STEVE_TEXTURE;
            }
        };
    }
}
