package com.lifeledger.ledger.account;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@TableName("ledger_account")
@Getter
@NoArgsConstructor(access = AccessLevel.PRIVATE)
class LedgerAccount {

    @TableId(type = IdType.AUTO)
    private Long id;
    private long ledgerId;
    private String name;

    LedgerAccount(long ledgerId, String name) {
        this.ledgerId = ledgerId;
        this.name = name;
    }
}
