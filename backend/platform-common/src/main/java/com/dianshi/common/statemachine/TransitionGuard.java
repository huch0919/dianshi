package com.dianshi.common.statemachine;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.dianshi.common.error.IllegalStateTransitionException;

/**
 * 显式状态迁移白名单。只允许迁移表中声明的有向边，其余一律抛领域异常。
 */
public final class TransitionGuard<E extends Enum<E>> {

    private final Class<E> stateType;
    private final Map<E, Set<E>> allowedTargets;

    private TransitionGuard(Class<E> stateType, Map<E, Set<E>> allowedTargets) {
        this.stateType = stateType;
        this.allowedTargets = allowedTargets;
    }

    public static <E extends Enum<E>> TransitionGuard<E> of(Class<E> stateType,
                                                             Map<E, ? extends Collection<E>> transitions) {
        Objects.requireNonNull(stateType, "stateType");
        Objects.requireNonNull(transitions, "transitions");
        Map<E, Set<E>> copy = new EnumMap<>(stateType);
        transitions.forEach((from, targets) -> {
            Objects.requireNonNull(from, "from state");
            Set<E> targetSet = targets == null || targets.isEmpty()
                    ? EnumSet.noneOf(stateType)
                    : EnumSet.copyOf(targets);
            copy.put(from, Collections.unmodifiableSet(targetSet));
        });
        return new TransitionGuard<>(stateType, Collections.unmodifiableMap(copy));
    }

    public static <E extends Enum<E>> TransitionGuard<E> terminalOnly(Class<E> stateType, E terminal) {
        Map<E, Set<E>> transitions = new EnumMap<>(stateType);
        transitions.put(terminal, EnumSet.noneOf(stateType));
        return of(stateType, transitions);
    }

    public boolean canTransition(E from, E to) {
        if (from == null || to == null) {
            return false;
        }
        return allowedTargets.getOrDefault(from, Set.of()).contains(to);
    }

    public void assertTransition(E from, E to) {
        if (!canTransition(from, to)) {
            throw new IllegalStateTransitionException(from, to);
        }
    }

    public Set<E> targetsOf(E from) {
        return allowedTargets.getOrDefault(from, Set.of());
    }

    public Class<E> stateType() {
        return stateType;
    }
}
