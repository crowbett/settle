package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreateTransferTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @Test
    void fingerprintIsStableForEqualRequests() {
        assertThat(new CreateTransfer(a, b, 100, "USD", "rent").fingerprint())
                .isEqualTo(new CreateTransfer(a, b, 100, "USD", "rent").fingerprint())
                .hasSize(64);
    }

    @Test
    void fingerprintChangesWithAnyField() {
        String base = new CreateTransfer(a, b, 100, "USD", "rent").fingerprint();
        assertThat(new CreateTransfer(a, b, 101, "USD", "rent").fingerprint()).isNotEqualTo(base);
        assertThat(new CreateTransfer(b, a, 100, "USD", "rent").fingerprint()).isNotEqualTo(base);
        assertThat(new CreateTransfer(a, b, 100, "USD", null).fingerprint()).isNotEqualTo(base);
    }

    /** The hash stored before pending transfers existed, so a retry spanning the upgrade still replays. */
    @Test
    void anImmediateTransferHashesAsItAlwaysHas() {
        UUID from = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID to = UUID.fromString("00000000-0000-0000-0000-000000000002");

        assertThat(new CreateTransfer(from, to, 100, "USD", "rent").fingerprint())
                .isEqualTo("1a702dd258d1877c346390d65a218979787265f438992d80c6bb160c325b4c60");
    }

    @Test
    void aPendingTransferHashesDifferentlyFromAnImmediateOneAndByTimeout() {
        String immediate = new CreateTransfer(a, b, 100, "USD", "rent").fingerprint();
        String pending = CreateTransfer.pending(a, b, 100, "USD", "rent", Duration.ofHours(1))
                .fingerprint();

        assertThat(pending).isNotEqualTo(immediate);
        assertThat(CreateTransfer.pending(a, b, 100, "USD", "rent", Duration.ofHours(2))
                        .fingerprint())
                .isNotEqualTo(pending);
        assertThat(ResolvePendingTransfer.post(a, null).fingerprint())
                .isNotEqualTo(ResolvePendingTransfer.post(a, 100L).fingerprint())
                .isNotEqualTo(ResolvePendingTransfer.voiding(a).fingerprint());
    }

    @Test
    void rejectsNonPositiveTimeouts() {
        assertThatThrownBy(() -> CreateTransfer.pending(a, b, 1, "USD", null, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTransfersToTheSameAccount() {
        assertThatThrownBy(() -> new CreateTransfer(a, a, 100, "USD", null)).isInstanceOf(SameAccountException.class);
    }

    @Test
    void rejectsNonPositiveAmounts() {
        assertThatThrownBy(() -> new CreateTransfer(a, b, 0, "USD", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
