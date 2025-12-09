// File: src/main/java/bench/GameCharacterBenchmark.java
package bench;

import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;
import org.openjdk.jmh.annotations.CompilerControl;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Reports average execution time (ns/op) for three paths:
 * 1) Dynamic dispatch via random + reflection (optimizer-defeating)
 * 2) Static monomorphic call (optimized)
 * 3) Enum-based inference (predictable switch, non-virtual)
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 8, time = 700, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 2, jvmArgsAppend = {
        "-XX:+UnlockDiagnosticVMOptions",
        "-XX:+PrintCompilation"
})
@State(Scope.Thread)
public class GameCharacterBenchmark {

    // --- Base interface ---
    public interface CharacterRole {
        @CompilerControl(CompilerControl.Mode.DONT_INLINE)
        String performAction(double stamina, int skill);
    }

    // --- Subclasses ---
    public static final class Warrior implements CharacterRole {
        @Override
        @CompilerControl(CompilerControl.Mode.DONT_INLINE)
        public String performAction(double stamina, int skill) {
            // Lightweight math to avoid trivial constant folding
            double damage = stamina * (1.0 + (skill & 7) * 0.05) + 3.0;
            return (damage > 10.0) ? "Swinging sword" : "Shield bash";
        }
    }

    public static final class Mage implements CharacterRole {
        @Override
        @CompilerControl(CompilerControl.Mode.DONT_INLINE)
        public String performAction(double stamina, int skill) {
            double power = Math.sin(stamina) * (1.0 + skill * 0.01);
            return (power > 0.5) ? "Casting fireball" : "Channeling mana";
        }
    }

    public static final class Healer implements CharacterRole {
        @Override
        @CompilerControl(CompilerControl.Mode.DONT_INLINE)
        public String performAction(double stamina, int skill) {
            double heal = Math.sqrt(stamina + skill) * 0.9;
            return (heal > 2.0) ? "Healing ally" : "Preparing herbs";
        }
    }

    public static final class Rogue implements CharacterRole {
        @Override
        @CompilerControl(CompilerControl.Mode.DONT_INLINE)
        public String performAction(double stamina, int skill) {
            long mask = 0x9E3779B97F4A7C15L ^ (skill * 17L);
            double stealth = ((double)(mask & 0xFFFF)) / 65536.0;
            return (stealth + stamina > 1.2) ? "Sneaking attack" : "Hiding in shadows";
        }
    }

    // --- Reflection inventory for dynamic selection ---
    private final List<Class<? extends CharacterRole>> roles =
            Arrays.asList(Warrior.class, Mage.class, Healer.class, Rogue.class);

    private Constructor<? extends CharacterRole>[] ctors;

    @Setup(Level.Trial)
    public void setup() {
        @SuppressWarnings("unchecked")
        Constructor<? extends CharacterRole>[] temp = new Constructor[roles.size()];
        try {
            for (int i = 0; i < roles.size(); i++) {
                temp[i] = roles.get(i).getDeclaredConstructor();
                temp[i].setAccessible(true);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Constructor cache failed", e);
        }
        ctors = temp;
    }

    // --- Helper: unpredictable selection with reflection ---
    @CompilerControl(CompilerControl.Mode.DONT_INLINE)
    private CharacterRole randomRole() {
        int idx = ThreadLocalRandom.current().nextInt(ctors.length);
        try {
            return ctors[idx].newInstance();
        } catch (ReflectiveOperationException e) {
            return new Warrior(); // fallback
        }
    }

    // --- Static path (monomorphic) ---
    private final CharacterRole staticRole = new Warrior();

    // --- Enum inference (predictable switch, non-virtual) ---
    public enum RoleKind { WARRIOR, MAGE, HEALER, ROGUE }

    @CompilerControl(CompilerControl.Mode.DONT_INLINE)
    private RoleKind randomKind() {
        return RoleKind.values()[ThreadLocalRandom.current().nextInt(RoleKind.values().length)];
    }

    @CompilerControl(CompilerControl.Mode.DONT_INLINE)
    private String applyEnum(RoleKind kind, double stamina, int skill) {
        // Mirrors the behaviors without virtual dispatch
        switch (kind) {
            case WARRIOR: {
                double damage = stamina * (1.0 + (skill & 7) * 0.05) + 3.0;
                return (damage > 10.0) ? "Swinging sword" : "Shield bash";
            }
            case MAGE: {
                double power = Math.sin(stamina) * (1.0 + skill * 0.01);
                return (power > 0.5) ? "Casting fireball" : "Channeling mana";
            }
            case HEALER: {
                double heal = Math.sqrt(stamina + skill) * 0.9;
                return (heal > 2.0) ? "Healing ally" : "Preparing herbs";
            }
            case ROGUE: {
                long mask = 0x9E3779B97F4A7C15L ^ (skill * 17L);
                double stealth = ((double)(mask & 0xFFFF)) / 65536.0;
                return (stealth + stamina > 1.2) ? "Sneaking attack" : "Hiding in shadows";
            }
            default:
                return "Idle";
        }
    }

    // --- Benchmarks (ns/op) ---

    /**
     * Dynamic path: random + reflection creates unpredictable types,
     * preventing devirtualization and inlining; includes allocation cost.
     */
    @Benchmark
    public void dynamic_dispatch_reflection(Blackhole bh) {
        double stamina = ThreadLocalRandom.current().nextDouble();
        int skill = ThreadLocalRandom.current().nextInt();
        CharacterRole role = randomRole();
        String res = role.performAction(stamina, skill);
        bh.consume(res);
    }

    /**
     * Static path: monomorphic call into a known class, enabling inlining.
     */
    @Benchmark
    public void static_monomorphic_call(Blackhole bh) {
        double stamina = ThreadLocalRandom.current().nextDouble();
        int skill = ThreadLocalRandom.current().nextInt();
        String res = staticRole.performAction(stamina, skill);
        bh.consume(res);
    }

    /**
     * Inference path: enum switch yields predictable, non-virtual control flow.
     */
    @Benchmark
    public void static_enum_inference(Blackhole bh) {
        double stamina = ThreadLocalRandom.current().nextDouble();
        int skill = ThreadLocalRandom.current().nextInt();
        RoleKind kind = randomKind();
        String res = applyEnum(kind, stamina, skill);
        bh.consume(res);
    }
}