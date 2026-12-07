package com.lifeledger.ledger.category;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lifeledger.ledger.book.LedgerBookService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerCategoryService {

    private final LedgerBookService books;
    private final LedgerCategoryMapper mapper;

    LedgerCategory create(long ownerId, long ledgerId, String name, LedgerCategoryType type) {
        books.requireOwnedLedger(ownerId, ledgerId);
        LedgerCategory category = new LedgerCategory(ledgerId, name, type);
        mapper.insert(category);
        return category;
    }

    List<LedgerCategory> list(long ownerId, long ledgerId) {
        books.requireOwnedLedger(ownerId, ledgerId);
        return mapper.selectList(Wrappers.<LedgerCategory>lambdaQuery()
                .eq(LedgerCategory::getLedgerId, ledgerId)
                .orderByDesc(LedgerCategory::getId));
    }

    /** Checks whether the category belongs to the ledger and has the required direction. */
    public boolean containsCategory(long ledgerId, long categoryId, LedgerCategoryType type) {
        return mapper.exists(Wrappers.<LedgerCategory>lambdaQuery()
                .eq(LedgerCategory::getLedgerId, ledgerId)
                .eq(LedgerCategory::getId, categoryId)
                .eq(LedgerCategory::getType, type));
    }
}
