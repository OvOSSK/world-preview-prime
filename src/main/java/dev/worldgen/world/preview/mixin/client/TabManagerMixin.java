// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.mixin.client;

import dev.worldgen.world.preview.client.gui.screens.PreviewTab;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabManager;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TabManager.class)
public abstract class TabManagerMixin {

    @Shadow public abstract @Nullable Tab getCurrentTab();

    @Inject(method = "setCurrentTab(Lnet/minecraft/client/gui/components/tabs/Tab;ZZ)V", at = @At("HEAD"))
    private void onTabChange(Tab tab, boolean playSound, boolean addWidgets, CallbackInfo ci) {
        if (tab == getCurrentTab()) {
            return;
        }
        if (tab instanceof PreviewTab previewTab) {
            previewTab.mainScreenWidget().start();
        } else if (getCurrentTab() instanceof PreviewTab previewTab) {
            previewTab.mainScreenWidget().stop();
        }
    }

}
