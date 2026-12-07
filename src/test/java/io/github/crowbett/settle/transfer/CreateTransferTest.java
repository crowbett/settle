package io.github.crowbett.settle.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void rejectsTransfersToTheSameAccount() {
        assertThatThrownBy(() -> new CreateTransfer(a, a, 100, "USD", null)).isInstanceOf(SameAccountException.class);
    }

    @Test
    void rejectsNonPositiveAmounts() {
        assertThatThrownBy(() -> new CreateTransfer(a, b, 0, "USD", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
