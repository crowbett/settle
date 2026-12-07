/**
 * Reporting: read models built from the transfer events on Kafka rather than from the ledger tables, so they consume
 * exactly what an external service would, with at-least-once delivery, and can be rebuilt by replaying the topic.
 */
@NullMarked
package io.github.crowbett.settle.reporting;

import org.jspecify.annotations.NullMarked;
