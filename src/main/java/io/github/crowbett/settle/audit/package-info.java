/**
 * The audit trail: an append-only record of who did what, to what, and how it ended. Every change is recorded in the
 * transaction that makes it, so a change can never commit without its record. Denied and failed requests are recorded
 * too, in their own transaction. Successful reads and idempotent replays change nothing and are not recorded.
 */
@NullMarked
package io.github.crowbett.settle.audit;

import org.jspecify.annotations.NullMarked;
