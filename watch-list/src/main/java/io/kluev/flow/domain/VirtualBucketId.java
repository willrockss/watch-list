package io.kluev.flow.domain;

import java.util.Objects;

/**
 * DOM-004: validated virtual bucket identifier.
 * <p>
 * Range {@code [0, 15]}. Seeded buckets are fixed at 16 for the first release.
 * <p>
 * DOM-015: bucket assignment is derived from the business key via
 * {@code Math.floorMod(businessKey.value().hashCode(), 16)}.
 */
public record VirtualBucketId(int value) {

    public static final int BUCKET_COUNT = 16;
    public static final int MIN_VALUE = 0;
    public static final int MAX_VALUE = 15;

    public VirtualBucketId {
        if (value < MIN_VALUE || value > MAX_VALUE) {
            throw new IllegalArgumentException("Bucket id must be in [0, 15]");
        }
    }

    /**
     * DOM-015: compute the virtual bucket for a business key.
     * <p>
     * Uses {@code Math.floorMod} so negative hashes map into {@code [0, 15]}
     * deterministically. Identical business keys always map to the same bucket.
     */
    public static VirtualBucketId fromBusinessKey(BusinessKey businessKey) {
        Objects.requireNonNull(businessKey, "Business key must not be null");
        return new VirtualBucketId(Math.floorMod(businessKey.value().hashCode(), BUCKET_COUNT));
    }
}
