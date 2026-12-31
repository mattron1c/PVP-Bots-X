package org.altarsmp.pbx.item;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import org.altarsmp.pbx.PbxMod;
import software.bernie.geckolib.animatable.GeoItem;
import software.bernie.geckolib.animatable.client.GeoRenderProvider;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animatable.manager.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.model.DefaultedItemGeoModel;
import software.bernie.geckolib.renderer.GeoItemRenderer;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.function.Consumer;

/**
 * Shared GeckoLib plumbing: a looping idle animation, plus a triggerable
 * "use" animation the server fires when the item does something.
 * Assets live at geckolib/models/item/&lt;id&gt;.geo.json,
 * geckolib/animations/item/&lt;id&gt;.animation.json and textures/item/&lt;id&gt;.png.
 */
public abstract class GeoAnimatedItem extends Item implements GeoItem {

    private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
    protected static final RawAnimation USE = RawAnimation.begin().thenPlay("use");

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private final String modelId;

    protected GeoAnimatedItem(Properties properties, String modelId) {
        super(properties);
        this.modelId = modelId;
        GeoItem.registerSyncedAnimatable(this);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<GeoAnimatedItem>("idle", 4, state -> state.setAndContinue(IDLE)));
        controllers.add(new AnimationController<GeoAnimatedItem>("action", 2, state -> software.bernie.geckolib.animation.object.PlayState.STOP)
                .triggerableAnim("use", USE));
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    @Override
    public void createGeoRenderer(Consumer<GeoRenderProvider> consumer) {
        final String id = modelId;
        consumer.accept(new GeoRenderProvider() {
            private GeoItemRenderer<GeoAnimatedItem> renderer;

            @Override
            public GeoItemRenderer<?> getGeoItemRenderer() {
                if (renderer == null) {
                    renderer = new GeoItemRenderer<>(new DefaultedItemGeoModel<GeoAnimatedItem>(Identifier.fromNamespaceAndPath(PbxMod.ID, id)));
                }
                return renderer;
            }
        });
    }
}
