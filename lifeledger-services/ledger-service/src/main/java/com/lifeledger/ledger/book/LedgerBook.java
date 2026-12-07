package com.lifeledger.ledger.book;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@TableName("ledger_book")
@Getter
@NoArgsConstructor(access = AccessLevel.PRIVATE)
class LedgerBook {

    @TableId(type = IdType.AUTO)
    private Long id;
    private long ownerId;
    private String name;
    private String currency;
    private String timeZone;

    LedgerBook(long ownerId, String name) {
        this.ownerId = ownerId;
        this.name = name;
        this.currency = "CNY";
        this.timeZone = "Asia/Shanghai";
    }
}
