package com.lifeledger.ledger.record;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

@Mapper
interface LedgerRecordMapper extends BaseMapper<LedgerRecord> {

    @Select("SELECT COALESCE(SUM(amount), 0) FROM ledger_record "
            + "WHERE original_record_id = #{originalId} AND id <> #{excludedId}")
    BigDecimal refundTotal(@Param("originalId") long originalId, @Param("excludedId") long excludedId);

    @Select("SELECT r.* FROM ledger_record r WHERE r.id > #{after} AND r.id <= #{through} "
            + "AND NOT EXISTS (SELECT 1 FROM ledger_record_outbox o WHERE o.record_id = r.id) "
            + "ORDER BY r.id LIMIT #{batchSize}")
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    List<LedgerRecord> withoutOutbox(@Param("after") long after, @Param("through") long through,
                                     @Param("batchSize") int batchSize);
}
