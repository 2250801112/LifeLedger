package com.lifeledger.ledger.account;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lifeledger.ledger.book.LedgerBookService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerAccountService {

    private final LedgerBookService books;
    private final LedgerAccountMapper mapper;

    LedgerAccount create(long ownerId, long ledgerId, String name) {
        books.requireOwnedLedger(ownerId, ledgerId);
        LedgerAccount account = new LedgerAccount(ledgerId, name);
        mapper.insert(account);
        return account;
    }

    List<LedgerAccount> list(long ownerId, long ledgerId) {
        books.requireOwnedLedger(ownerId, ledgerId);
        return mapper.selectList(Wrappers.<LedgerAccount>lambdaQuery()
                .eq(LedgerAccount::getLedgerId, ledgerId)
                .orderByDesc(LedgerAccount::getId));
    }

    /** Checks whether the account belongs to the given ledger. */
    public boolean containsAccount(long ledgerId, long accountId) {
        return mapper.exists(Wrappers.<LedgerAccount>lambdaQuery()
                .eq(LedgerAccount::getLedgerId, ledgerId)
                .eq(LedgerAccount::getId, accountId));
    }
}
