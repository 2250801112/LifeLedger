package com.lifeledger.ledger.statement;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@TableName("ledger_import_task")
class ImportTask {

    @TableId(type = IdType.AUTO)
    private Long id;
    private long ledgerId;
    private String objectKey;
    private Status status;
    private int rowCount;
    private int importedCount;
    private int skippedCount;
    private int failedCount;
    private String errorCode;

    ImportTask(long ledgerId, String objectKey) {
        this.ledgerId = ledgerId;
        this.objectKey = objectKey;
        this.status = Status.CREATED;
    }

    enum Status {
        CREATED, PARSING, PREVIEW_READY, IMPORTING, SUCCEEDED, PARTIAL_FAILED, FAILED
    }

    @Getter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    static final class Response {
        private final String id;
        private final String ledgerId;
        private final Status status;
        private final int rowCount;
        private final int importedCount;
        private final int skippedCount;
        private final int failedCount;
        private final String errorCode;

        Response(ImportTask task) {
            this.id = task.id.toString();
            this.ledgerId = Long.toString(task.ledgerId);
            this.status = task.status;
            this.rowCount = task.rowCount;
            this.importedCount = task.importedCount;
            this.skippedCount = task.skippedCount;
            this.failedCount = task.failedCount;
            this.errorCode = task.errorCode;
        }
    }
}
