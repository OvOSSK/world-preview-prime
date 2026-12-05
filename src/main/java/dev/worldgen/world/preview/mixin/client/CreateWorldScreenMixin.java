// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.mixin.client;

import dev.worldgen.world.preview.WorldPreview;
import dev.worldgen.world.preview.client.gui.screens.PreviewTab;
import net.minecraft.client.gui.components.tabs.MenuTabBar;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {

    @Shadow @Final private TabManager tabManager;
    @Shadow private MenuTabBar tabNavigationBar;

    @Unique
    private PreviewTab previewTab;
    @Unique
    private boolean restorePreviewTab;

    @Inject(method = "init", at = @At("HEAD"))
    private void rememberPreviewTab(CallbackInfo ci) {
        restorePreviewTab = previewTab != null && tabManager.getCurrentTab() == previewTab;
        if (restorePreviewTab) {
            previewTab.mainScreenWidget().setRebuildingTabs(true);
        }
    }

    @ModifyArg(
            method = "init",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/tabs/MenuTabBar$Builder;addTabs([Lnet/minecraft/client/gui/components/tabs/Tab;)Lnet/minecraft/client/gui/components/tabs/MenuTabBar$Builder;")
    )
    private Tab[] appendPreviewTab(Tab[] vanillaTabs) {
        if (previewTab == null) {
            previewTab = new PreviewTab((CreateWorldScreen) (Object) this);
        }
        Tab[] tabs = Arrays.copyOf(vanillaTabs, vanillaTabs.length + 1);
        tabs[vanillaTabs.length] = previewTab;
        return tabs;
    }

    @ModifyArg(
            method = "init",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/tabs/MenuTabBar;selectTab(IZ)V"),
            index = 0
    )
    private int initialTab(int defaultTab) {
        return restorePreviewTab ? tabNavigationBar.getTabs().indexOf(previewTab) : defaultTab;
    }

    @Inject(method = "init", at = @At("RETURN"))
    private void restorePreviewTab(CallbackInfo ci) {
        if (restorePreviewTab) {
            previewTab.visitChildren(((ScreenAccessor) this)::addPreviewWidget);
            previewTab.mainScreenWidget().setRebuildingTabs(false);
        }
    }

    @Inject(method = {"popScreen", "onCreate"}, at = @At("HEAD"))
    private void saveConfigOnClose(CallbackInfo ci) {
        if (previewTab != null) {
            previewTab.close();
            previewTab = null;
        }
        WorldPreview.saveConfig();
    }

}
