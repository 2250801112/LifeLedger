package com.lifeledger.ledger.record;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("ledger_record")
@Getter
@NoArgsConstructor(access = AccessLevel.PRIVATE)
class LedgerRecord {

    @TableId(type = IdType.AUTO)
    private Long id;
    private long ledgerId;
    private long accountId;
    private Long categoryId;
    private Long toAccountId;
    private Long originalRecordId;
    private LedgerRecordType type;
    private BigDecimal amount;
    private LocalDateTime occurredAt;
    private String note;
    private int version;

    LedgerRecord(long ledgerId, RecordRequest request, LedgerRecord original) {
        this.ledgerId = ledgerId;
        this.accountId = original == null ? request.getAccountId() : original.getAccountId();
        this.categoryId = original == null ? request.getCategoryId() : original.getCategoryId();
        this.toAccountId = request.getToAccountId();
        this.originalRecordId = request.getOriginalRecordId();
        this.type = request.getType();
        this.amount = request.getAmount();
        this.occurredAt = request.getOccurredAt();
        this.note = request.getNote();
        this.version = 1;
    }
}
