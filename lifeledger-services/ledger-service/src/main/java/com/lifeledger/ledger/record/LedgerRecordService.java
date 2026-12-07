package com.lifeledger.ledger.record;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifeledger.ledger.account.LedgerAccountService;
import com.lifeledger.ledger.book.LedgerBookService;
import com.lifeledger.ledger.category.LedgerCategoryService;
import com.lifeledger.ledger.category.LedgerCategoryType;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.codec.Hex;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerRecordService {

    private final LedgerBookService books;
    private final LedgerAccountService accounts;
    private final LedgerCategoryService categories;
    private final LedgerRecordMapper records;
    private final RecordCreationMapper creations;
    private final RecordChangeOutbox outbox;
    private final ObjectMapper json;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RecordResponse create(long owner, long ledger, String key, RecordRequest request) {
        books.requireOwnedLedger(owner, ledger);
        String hash = hash(request);
        outbox.lockLedger(ledger);
        creations.claim(owner, ledger, key, hash);
        RecordCreationMapper.Creation creation = creations.find(owner, ledger, key);
        if (!hash.equals(creation.getHash())) {
            throw conflict("IDEMPOTENCY_CONFLICT");
        }
        try {
            if (creation.getResponse() != null) {
                return json.readValue(creation.getResponse(), RecordResponse.class);
            }
            NewRecord inserted = insertRecord(ledger, request);
            outbox.append(inserted.record, inserted.original, false);
            RecordResponse response = new RecordResponse(inserted.record);
            creations.complete(owner, ledger, key, json.writeValueAsString(response));
            return response;
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot encode or read the recorded creation response", error);
        }
    }

    /** Persists a row and returns its event data for the caller's import batch transaction. */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = ResponseStatusException.class)
    public NewRecord importRecord(long ledger, RecordRequest request) {
        if (request.getVersion() != null) {
            throw RecordRequest.invalid();
        }
        outbox.lockLedger(ledger);
        return insertRecord(ledger, request);
    }

    /** Writes the imported events before the same transaction commits the records and row results. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendImportedChanges(List<NewRecord> changes) {
        // Applying the batch's reductions first prevents an intermediate budget spike absent from committed totals.
        changes.stream().sorted(Comparator.comparing(change -> change.record.getType() != LedgerRecordType.REFUND))
                .forEach(change -> outbox.append(change.record, change.original, false));
    }

    private NewRecord insertRecord(long ledger, RecordRequest request) {
        LedgerRecord original = null;
        if (request.getType() == LedgerRecordType.REFUND) {
            original = lockOriginal(ledger, request.getOriginalRecordId());
            requireRefundCapacity(original, request.getAmount(), 0);
        } else {
            validateReferences(ledger, request);
        }
        LedgerRecord record = new LedgerRecord(ledger, request, original);
        records.insert(record);
        return new NewRecord(record, original);
    }

    /** Event data for a newly inserted record within its still-open transaction. */
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class NewRecord {
        private final LedgerRecord record;
        private final LedgerRecord original;

        /** Returns the generated record ID for the import row result. */
        public long getId() {
            return record.getId();
        }
    }

    List<RecordResponse> list(long owner, long ledger, Long account, Long category, LedgerRecordType type,
                              LocalDateTime from, LocalDateTime to) {
        books.requireOwnedLedger(owner, ledger);
        return records.selectList(Wrappers.<LedgerRecord>lambdaQuery()
                        .eq(LedgerRecord::getLedgerId, ledger)
                        .and(account != null, match -> match.eq(LedgerRecord::getAccountId, account)
                                .or().eq(LedgerRecord::getToAccountId, account))
                        .eq(category != null, LedgerRecord::getCategoryId, category)
                        .eq(type != null, LedgerRecord::getType, type)
                        .ge(from != null, LedgerRecord::getOccurredAt, from)
                        .lt(to != null, LedgerRecord::getOccurredAt, to)
                        .orderByDesc(LedgerRecord::getOccurredAt, LedgerRecord::getId))
                .stream().map(RecordResponse::new).collect(Collectors.toList());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RecordResponse update(long owner, long id, RecordRequest request, int version) {
        LedgerRecord previous = ownedRecord(owner, id);
        outbox.lockLedger(previous.getLedgerId());
        LedgerRecord original = lockRefundOriginal(previous);
        previous = lockCurrentRecord(previous, version);
        if (!Objects.equals(previous.getOriginalRecordId(), request.getOriginalRecordId())) {
            throw RecordRequest.invalid();
        }
        if (original == null) {
            requireEditableExpense(previous, request);
            validateReferences(previous.getLedgerId(), request);
        } else {
            requireRefundCapacity(original, request.getAmount(), id);
        }
        int changed = records.update(null, recordVersion(previous, version)
                .set(LedgerRecord::getAccountId, original == null ? request.getAccountId() : original.getAccountId())
                .set(LedgerRecord::getToAccountId, request.getToAccountId())
                .set(LedgerRecord::getCategoryId, original == null ? request.getCategoryId() : original.getCategoryId())
                .set(LedgerRecord::getType, request.getType())
                .set(LedgerRecord::getAmount, request.getAmount())
                .set(LedgerRecord::getOccurredAt, request.getOccurredAt())
                .set(LedgerRecord::getNote, request.getNote())
                .setSql("version = version + 1"));
        requireChanged(changed);
        LedgerRecord updated = records.selectById(id);
        outbox.append(updated, original, false);
        return new RecordResponse(updated);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(long owner, long id, int version) {
        LedgerRecord record = ownedRecord(owner, id);
        outbox.lockLedger(record.getLedgerId());
        LedgerRecord original = lockRefundOriginal(record);
        record = lockCurrentRecord(record, version);
        if (record.getType() == LedgerRecordType.EXPENSE && records.refundTotal(id, 0).signum() > 0) {
            throw conflict("EXPENSE_HAS_REFUNDS");
        }
        requireChanged(records.delete(recordVersion(record, version)));
        outbox.append(record, original, true);
    }

    /** Validates a preview row using the manual record rules and returns its canonical fingerprint. */
    public String previewSignature(long ledger, RecordRequest request) {
        if (request.getType() == LedgerRecordType.REFUND) {
            LedgerRecord original = requireOriginal(ledger, request.getOriginalRecordId(), false);
            requireRefundCapacity(original, request.getAmount(), 0);
        } else {
            validateReferences(ledger, request);
        }
        return digest(similarityFields(request));
    }

    /** Finds an existing transaction with matching references, amount, type and occurrence time. */
    public boolean matchesExisting(long ledger, RecordRequest request) {
        var query = Wrappers.<LedgerRecord>lambdaQuery()
                .eq(LedgerRecord::getLedgerId, ledger)
                .eq(LedgerRecord::getType, request.getType())
                .eq(LedgerRecord::getAmount, request.getAmount())
                .eq(LedgerRecord::getOccurredAt, request.getOccurredAt())
                .eq(request.getAccountId() != null, LedgerRecord::getAccountId, request.getAccountId())
                .eq(request.getCategoryId() != null, LedgerRecord::getCategoryId, request.getCategoryId())
                .eq(request.getToAccountId() != null, LedgerRecord::getToAccountId, request.getToAccountId())
                .eq(request.getOriginalRecordId() != null, LedgerRecord::getOriginalRecordId, request.getOriginalRecordId());
        return records.exists(query);
    }

    private LedgerRecord ownedRecord(long owner, long id) {
        LedgerRecord record = records.selectById(id);
        if (record == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        books.requireOwnedLedger(owner, record.getLedgerId());
        return record;
    }

    // Refunds lock the original before locking the refund row. Expense mutations lock that same original.
    private LedgerRecord lockRefundOriginal(LedgerRecord record) {
        return record.getType() == LedgerRecordType.REFUND
                ? lockOriginal(record.getLedgerId(), record.getOriginalRecordId()) : null;
    }

    private LedgerRecord lockOriginal(long ledger, long originalId) {
        return requireOriginal(ledger, originalId, true);
    }

    private LedgerRecord requireOriginal(long ledger, long originalId, boolean lock) {
        LedgerRecord original = records.selectOne(Wrappers.<LedgerRecord>lambdaQuery()
                .eq(LedgerRecord::getId, originalId)
                .eq(LedgerRecord::getLedgerId, ledger)
                .eq(LedgerRecord::getType, LedgerRecordType.EXPENSE)
                .last(lock, "FOR UPDATE"));
        if (original == null) {
            throw RecordRequest.invalid();
        }
        return original;
    }

    private LedgerRecord lockCurrentRecord(LedgerRecord record, int version) {
        LedgerRecord current = records.selectOne(Wrappers.<LedgerRecord>lambdaQuery()
                .eq(LedgerRecord::getId, record.getId()).last("FOR UPDATE"));
        if (current == null || current.getVersion() != version) {
            throw conflict("VERSION_CONFLICT");
        }
        return current;
    }

    private void requireRefundCapacity(LedgerRecord original, BigDecimal amount, long excludedRefundId) {
        BigDecimal total = records.refundTotal(original.getId(), excludedRefundId);
        if (total.add(amount).compareTo(original.getAmount()) > 0) {
            throw conflict("REFUND_LIMIT_EXCEEDED");
        }
    }

    private void requireEditableExpense(LedgerRecord record, RecordRequest request) {
        if (record.getType() != LedgerRecordType.EXPENSE) {
            return;
        }
        boolean changesCoreFields = request.getType() != record.getType()
                || !Objects.equals(request.getAccountId(), record.getAccountId())
                || !Objects.equals(request.getCategoryId(), record.getCategoryId())
                || request.getAmount().compareTo(record.getAmount()) != 0
                || !request.getOccurredAt().equals(record.getOccurredAt());
        if (changesCoreFields && records.refundTotal(record.getId(), 0).signum() > 0) {
            throw conflict("EXPENSE_HAS_REFUNDS");
        }
    }

    private void validateReferences(long ledger, RecordRequest request) {
        if (!accounts.containsAccount(ledger, request.getAccountId())) {
            throw RecordRequest.invalid();
        }
        boolean valid = request.getType() == LedgerRecordType.TRANSFER
                ? accounts.containsAccount(ledger, request.getToAccountId())
                : categories.containsCategory(ledger, request.getCategoryId(),
                        LedgerCategoryType.valueOf(request.getType().name()));
        if (!valid) {
            throw RecordRequest.invalid();
        }
    }

    private static LambdaUpdateWrapper<LedgerRecord> recordVersion(LedgerRecord record, int version) {
        return Wrappers.<LedgerRecord>lambdaUpdate()
                .eq(LedgerRecord::getId, record.getId())
                .eq(LedgerRecord::getLedgerId, record.getLedgerId())
                .eq(LedgerRecord::getVersion, version);
    }

    private static void requireChanged(int changed) {
        if (changed == 0) {
            throw conflict("VERSION_CONFLICT");
        }
    }

    private static ResponseStatusException conflict(String code) {
        return new ResponseStatusException(HttpStatus.CONFLICT, code);
    }

    private String hash(RecordRequest request) {
        // The existing idempotency hash includes the note; preview matching intentionally does not.
        List<Object> fields = new ArrayList<>(similarityFields(request));
        fields.add(request.getNote());
        return digest(fields);
    }

    private static List<Object> similarityFields(RecordRequest request) {
        if (request.getType() == LedgerRecordType.REFUND) {
            return List.of(request.getOriginalRecordId(), request.getType(), request.getAmount(),
                    request.getOccurredAt().toString());
        }
        long counterpart = request.getType() == LedgerRecordType.TRANSFER
                ? request.getToAccountId() : request.getCategoryId();
        return List.of(request.getAccountId(), counterpart, request.getType(), request.getAmount(),
                request.getOccurredAt().toString());
    }

    private String digest(List<Object> fields) {
        try {
            byte[] canonical = json.writeValueAsBytes(fields);
            return new String(Hex.encode(MessageDigest.getInstance("SHA-256").digest(canonical)));
        } catch (NoSuchAlgorithmException | JsonProcessingException error) {
            throw new IllegalStateException("Cannot hash the record request", error);
        }
    }
}
