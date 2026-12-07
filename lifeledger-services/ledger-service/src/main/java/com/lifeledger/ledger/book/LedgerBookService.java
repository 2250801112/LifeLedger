package com.lifeledger.ledger.book;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerBookService {

    private final LedgerBookMapper mapper;

    LedgerBook create(long ownerId, String name) {
        LedgerBook ledger = new LedgerBook(ownerId, name);
        mapper.insert(ledger);
        return ledger;
    }

    List<LedgerBook> list(long ownerId) {
        return mapper.selectList(Wrappers.<LedgerBook>lambdaQuery()
                .eq(LedgerBook::getOwnerId, ownerId)
                .orderByDesc(LedgerBook::getId));
    }

    /** Requires the ledger to be visible to its authenticated owner. */
    public void requireOwnedLedger(long ownerId, long ledgerId) {
        boolean owned = mapper.exists(Wrappers.<LedgerBook>lambdaQuery()
                .eq(LedgerBook::getId, ledgerId)
                .eq(LedgerBook::getOwnerId, ownerId));
        if (!owned) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
    }

    String projectionRecordOrder(long ledgerId) {
        return mapper.projectionRecordOrder(ledgerId);
    }
}
