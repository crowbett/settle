package io.github.crowbett.settle.transfer;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface PostingRepository extends Repository<Posting, Long> {

    @Query("""
            select new io.github.crowbett.settle.transfer.StatementLine(
                p.id, p.transfer.id, p.amount, p.currency, p.createdAt)
            from Posting p
            where p.accountId = :accountId and p.id > :after
            order by p.id
            """)
    List<StatementLine> findStatement(UUID accountId, long after, Limit limit);
}
