package ac.grim.grimac.checks.impl.fly;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;

/**
 * Rideable entities the entity fly heuristics understand. Everything else (minecarts, which follow rails, the happy
 * ghast and other legitimate flyers, water mounts) is skipped on purpose.
 */
public enum EntityFlyKind {
    /** Boats and chest boats: no jumping, no gravity model of their own, floats on liquids. */
    BOAT(false, false),
    /** Horses, donkeys, mules and their variants: jump with the jump strength attribute. */
    HORSE(true, true),
    /** Camels share the horse physics for jumping. */
    CAMEL(true, true),
    PIG(false, true),
    STRIDER(false, true);

    private final boolean canJump;
    private final boolean livingPhysics;

    EntityFlyKind(boolean canJump, boolean livingPhysics) {
        this.canJump = canJump;
        this.livingPhysics = livingPhysics;
    }

    public boolean canJump() {
        return canJump;
    }

    /** True when the vertical movement follows (dy - gravity) * 0.98 like players do. */
    public boolean livingPhysics() {
        return livingPhysics;
    }

    /** @return the kind, or null for vehicles the heuristics do not cover */
    public static EntityFlyKind of(EntityType type) {
        if (type == null) return null;
        // Camels are horses in vanilla's class tree, so test them first
        if (EntityTypes.isTypeInstanceOf(type, EntityTypes.CAMEL)) return CAMEL;
        if (EntityTypes.isTypeInstanceOf(type, EntityTypes.ABSTRACT_HORSE)) return HORSE;
        if (EntityTypes.isTypeInstanceOf(type, EntityTypes.BOAT)) return BOAT;
        if (EntityTypes.isTypeInstanceOf(type, EntityTypes.PIG)) return PIG;
        if (EntityTypes.isTypeInstanceOf(type, EntityTypes.STRIDER)) return STRIDER;
        return null;
    }
}
