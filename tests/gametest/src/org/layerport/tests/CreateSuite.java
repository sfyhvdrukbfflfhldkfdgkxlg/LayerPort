package org.layerport.tests;

import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHooks;

/** Test-only reporter. Load in a fresh loopback test world, never in a production installation. */
@Mod("layerport_gametests")
public final class CreateSuite implements TestReporter {
    private static boolean ready;

    public CreateSuite() {
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, this::register);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, this::tick);
    }

    private void tick(ServerTickEvent.Post event) {
        // A regular dedicated server doesn't schedule the development GameTest ticker.
        // In this disposable fixture, drive the actual ticker once per normal server tick.
        if (ready && !GameTestHooks.isGametestEnabled() && event.getServer().tickRateManager().runsNormally())
            GameTestTicker.SINGLETON.tick();
    }

    private void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("layerport.isolatedGameTest"))
            throw new IllegalStateException("This test-only jar must be confined to a disposable world");
        if (!ready) {
            Set<Method> suite = new LinkedHashSet<>();
            try {
                Class<?> create = Class.forName("com.simibubi.create.infrastructure.gametest.CreateGameTests");
                create.getMethod("registerTests",RegisterGameTestsEvent.class).invoke(null,new RegisterGameTestsEvent(suite));
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Unable to read Create's packaged GameTests",error);
            }
            if (!GameTestRegistry.getAllTestFunctions().isEmpty())
                throw new IllegalStateException("Tests already registered. Use this harness with normal production jars.");
            for (Method method : suite) GameTestRegistry.register(method,Set.of("create"));
            for (TestFunction test : GameTestRegistry.getAllTestFunctions())
                System.out.printf(Locale.ROOT,"LP_GT_CASE %s %s %b %b %d %d%n",test.testName(),test.structureName(),
                    test.required(),test.manualOnly(),test.maxTicks(),test.maxAttempts());
            if (GameTestRegistry.getAllTestFunctions().isEmpty()) throw new IllegalStateException("No GameTests registered");
            GlobalTestReporter.replaceWith(this);
            ready = true;
        }
        if (event.getDispatcher().getRoot().getChild("test") == null)
            TestCommand.register(event.getDispatcher());
    }

    @Override public void onTestFailed(GameTestInfo test) {
        System.out.printf(Locale.ROOT,"LP_GT_FAIL %s %d %s%n",test.getTestName(),test.getRunTime(),test.getError());
        if (test.getError()!=null) test.getError().printStackTrace(System.err);
    }

    @Override public void onTestSuccess(GameTestInfo test) {
        System.out.printf(Locale.ROOT,"LP_GT_PASS %s %d%n",test.getTestName(),test.getRunTime());
    }
}
