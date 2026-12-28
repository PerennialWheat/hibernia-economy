package io.paradaux.hibernia.testsupport;

/** Initialize registries before Mockito loads ServerPlayer, even when running a single test. */
public interface MinecraftTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapMinecraft() {
        try (var mods = org.mockito.Mockito.mockStatic(net.neoforged.fml.loading.LoadingModList.class)) {
            var empty = org.mockito.Mockito.mock(net.neoforged.fml.loading.LoadingModList.class);
            mods.when(net.neoforged.fml.loading.LoadingModList::get).thenReturn(empty);
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        }
    }
}
