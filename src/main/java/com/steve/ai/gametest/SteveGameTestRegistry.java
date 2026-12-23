package com.steve.ai.gametest;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Collects {@link SteveGameTest} methods into Minecraft test functions.
 *
 * <p>Loader entry points register {@link #collect()} into
 * {@code Registries.TEST_FUNCTION}. Ids follow the previous Forge naming scheme
 * ({@code namespace:snake_case_method_name}) so existing test references stay valid.</p>
 */
public final class SteveGameTestRegistry {
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();

    private static final List<Class<?>> TEST_CLASSES = List.of(
        SteveGameTests.class,
        LocalAutonomyGameTests.class,
        MiningSearchGameTests.class,
        SurvivalCraftGameTests.class,
        CompoundLocalGameTests.class,
        NeedsGameTests.class,
        NightGameTests.class,
        LifeGameTests.class,
        EscapeGameTests.class,
        DuskGameTests.class,
        SkillGameTests.class,
        SurvivalProofGameTests.class
    );

    public record TestFunction(Identifier id, Identifier structure, int maxTicks, int padding,
                               Consumer<GameTestHelper> function) {
    }

    private SteveGameTestRegistry() {
    }

    public static List<TestFunction> collect() {
        List<TestFunction> functions = new ArrayList<>();
        for (Class<?> testClass : TEST_CLASSES) {
            functions.addAll(collect(testClass));
        }
        return Collections.unmodifiableList(functions);
    }

    static List<TestFunction> collect(Class<?> testClass) {
        SteveGameTestNamespace namespaceAnnotation = testClass.getAnnotation(SteveGameTestNamespace.class);
        if (namespaceAnnotation == null || namespaceAnnotation.value().isEmpty()) {
            throw new IllegalArgumentException("Missing @SteveGameTestNamespace on " + testClass.getName());
        }
        String namespace = namespaceAnnotation.value();

        Method[] methods = testClass.getDeclaredMethods();
        // Deterministic registration order regardless of reflection order.
        java.util.Arrays.sort(methods, Comparator.comparing(Method::getName));

        List<TestFunction> functions = new ArrayList<>();
        for (Method method : methods) {
            SteveGameTest test = method.getAnnotation(SteveGameTest.class);
            if (test == null) {
                continue;
            }
            String owner = testClass.getName() + "." + method.getName();
            int modifiers = method.getModifiers();
            if (!Modifier.isPublic(modifiers) || !Modifier.isStatic(modifiers)
                || method.getParameterCount() != 1 || method.getParameterTypes()[0] != GameTestHelper.class) {
                throw new IllegalStateException(
                    "Invalid @SteveGameTest " + owner + ": expected public static void (GameTestHelper)");
            }

            MethodHandle handle;
            try {
                handle = LOOKUP.unreflect(method);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Failed to unreflect " + owner, e);
            }

            Identifier structure = test.structure().indexOf(':') >= 0
                ? Identifier.parse(test.structure())
                : Identifier.fromNamespaceAndPath(namespace, test.structure());

            functions.add(new TestFunction(
                Identifier.fromNamespaceAndPath(namespace, snake(method.getName())),
                structure,
                test.maxTicks(),
                test.padding(),
                helper -> invoke(handle, helper)));
        }
        return functions;
    }

    private static void invoke(MethodHandle handle, GameTestHelper helper) {
        try {
            handle.invoke(helper);
        } catch (Throwable t) {
            sneakyThrow(t);
        }
    }

    static String snake(String input) {
        StringBuilder result = new StringBuilder();
        for (char c : input.toCharArray()) {
            if (Character.isUpperCase(c)) {
                if (!result.isEmpty()) {
                    result.append('_');
                }
                result.append(Character.toLowerCase(c));
            } else {
                result.append(c);
            }
        }
        return result.toString().toLowerCase(Locale.ROOT);
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(Throwable t) throws E {
        throw (E) t;
    }
}
