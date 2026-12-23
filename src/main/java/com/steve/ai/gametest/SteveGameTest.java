package com.steve.ai.gametest;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Loader-neutral GameTest marker. {@link SteveGameTestRegistry} turns every annotated
 * {@code public static void method(GameTestHelper)} into a Minecraft test function, so
 * the same test classes run on Forge and NeoForge.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SteveGameTest {
    /** Structure template id; ids without a namespace use the class namespace. */
    String structure();

    int maxTicks() default 100;

    /** Empty blocks kept around the test, for scenes that Steve explores. */
    int padding() default 0;
}
