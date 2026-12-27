package io.kluev.flow.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VirtualBucketIdTest {

    @Test
    void accepts_lower_bound_zero() {
        assertThat(new VirtualBucketId(0).value()).isEqualTo(0);
    }

    @Test
    void accepts_upper_bound_fifteen() {
        assertThat(new VirtualBucketId(15).value()).isEqualTo(15);
    }

    @Test
    void rejects_negative() {
        assertThatThrownBy(() -> new VirtualBucketId(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejects_sixteen_and_above() {
        assertThatThrownBy(() -> new VirtualBucketId(16)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VirtualBucketId(Integer.MAX_VALUE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 7, 8, 14, 15})
    void accepts_every_value_in_range(int value) {
        assertThat(new VirtualBucketId(value).value()).isEqualTo(value);
    }

    // DOM-015 / DOM-016: bucket calculation from business keys.

    @Test
    void from_business_key_maps_negative_hash_into_range() {
        // Integer.MIN_VALUE is negative; its floorMod(16) must land in [0, 15].
        VirtualBucketId bucket = VirtualBucketId.fromBusinessKey(new BusinessKey(String.valueOf(Integer.MIN_VALUE)));
        assertThat(bucket.value()).isBetween(0, 15);
    }

    @Test
    void from_business_key_always_produces_value_in_range_for_negative_hashes() {
        for (int i = -1000; i < 0; i++) {
            VirtualBucketId bucket = VirtualBucketId.fromBusinessKey(new BusinessKey("neg-" + i));
            assertThat(bucket.value()).isBetween(0, 15);
        }
    }

    @Test
    void from_business_key_result_is_always_in_0_15() {
        for (int i = 0; i < 1000; i++) {
            VirtualBucketId bucket = VirtualBucketId.fromBusinessKey(new BusinessKey("key-" + i));
            assertThat(bucket.value()).isBetween(0, 15);
        }
    }

    @Test
    void identical_business_keys_map_to_identical_buckets() {
        BusinessKey key = new BusinessKey("user:42:movie:7");
        VirtualBucketId first = VirtualBucketId.fromBusinessKey(key);
        VirtualBucketId second = VirtualBucketId.fromBusinessKey(new BusinessKey("user:42:movie:7"));
        assertThat(first).isEqualTo(second);
        assertThat(first.value()).isEqualTo(second.value());
    }

    @Test
    void bucket_is_deterministic_across_many_identical_keys() {
        BusinessKey key = new BusinessKey("same-key");
        VirtualBucketId expected = VirtualBucketId.fromBusinessKey(key);
        for (int i = 0; i < 50; i++) {
            assertThat(VirtualBucketId.fromBusinessKey(new BusinessKey("same-key"))).isEqualTo(expected);
        }
    }

    @Test
    void from_business_key_rejects_null() {
        assertThatThrownBy(() -> VirtualBucketId.fromBusinessKey(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void negative_hash_business_key_is_still_in_range() {
        // Find a business key whose hashCode is negative and verify bucket mapping.
        String candidate = "neg-hash";
        int hash = candidate.hashCode();
        VirtualBucketId bucket = VirtualBucketId.fromBusinessKey(new BusinessKey(candidate));
        assertThat(bucket.value()).isEqualTo(Math.floorMod(hash, 16));
        assertThat(bucket.value()).isBetween(0, 15);
    }
}
