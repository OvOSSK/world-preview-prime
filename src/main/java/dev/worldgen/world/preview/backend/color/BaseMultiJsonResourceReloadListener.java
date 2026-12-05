// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.backend.color;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public abstract class BaseMultiJsonResourceReloadListener extends SimplePreparableReloadListener<Map<Identifier, List<JsonElement>>> {
    protected static final Gson GSON = (new GsonBuilder()).create();

    private final String filename;
    private final String legacyDirectory;

    protected BaseMultiJsonResourceReloadListener(String filename, String legacyDirectory) {
        this.filename = filename;
        this.legacyDirectory = legacyDirectory;
    }


    @Override
    protected Map<Identifier, List<JsonElement>> prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        Map<Identifier, List<JsonElement>> res = new LinkedHashMap<>();
        loadAllForLocation(resourceManager, res, Identifier.fromNamespaceAndPath("c", "worldgen/" + filename));
        resourceManager.listResourceStacks(legacyDirectory, id -> id.getPath().endsWith(".json"))
                .entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> loadStack(res, entry.getKey(), entry.getValue()));
        for (String namespace : resourceManager.getNamespaces().stream().sorted().toList()) {
            loadAllForLocation(resourceManager, res, Identifier.fromNamespaceAndPath(namespace, filename));
            if (!namespace.equals("c")) {
                loadAllForLocation(resourceManager, res, Identifier.fromNamespaceAndPath(namespace, "worldgen/" + filename));
            }
        }
        return res;
    }

    private void loadAllForLocation(ResourceManager resourceManager, Map<Identifier, List<JsonElement>> res, Identifier rl) {
        loadStack(res, rl, resourceManager.getResourceStack(rl));
    }

    private void loadStack(Map<Identifier, List<JsonElement>> res, Identifier rl, List<Resource> resources) {
        for (Resource x : resources) {
            try (Reader reader = x.openAsReader()) {
                final List<JsonElement> jsonElements = res.computeIfAbsent(rl, z -> new ArrayList<>());
                jsonElements.add(GsonHelper.fromJson(GSON, reader, JsonElement.class));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
    }
}
