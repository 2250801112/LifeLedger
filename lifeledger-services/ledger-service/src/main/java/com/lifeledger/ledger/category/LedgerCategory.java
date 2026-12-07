package com.lifeledger.ledger.category;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@TableName("ledger_category")
@Getter
@NoArgsConstructor(access = AccessLevel.PRIVATE)
class LedgerCategory {

    @TableId(type = IdType.AUTO)
    private Long id;
    private long ledgerId;
    private String name;
    private LedgerCategoryType type;

    LedgerCategory(long ledgerId, String name, LedgerCategoryType type) {
        this.ledgerId = ledgerId;
        this.name = name;
        this.type = type;
    }
}
