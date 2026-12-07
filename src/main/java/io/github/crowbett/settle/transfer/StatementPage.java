package io.github.crowbett.settle.transfer;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** A page of statement lines; pass {@code nextCursor} as {@code after} to fetch the next page. */
public record StatementPage(
        List<StatementLine> items, @Nullable Long nextCursor) {}
