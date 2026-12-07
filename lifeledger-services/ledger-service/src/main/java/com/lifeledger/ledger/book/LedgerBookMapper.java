package com.lifeledger.ledger.book;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface LedgerBookMapper extends BaseMapper<LedgerBook> {

    @Select("SELECT CASE WHEN b.last_record_id < b.through_record_id AND EXISTS (SELECT 1 FROM ledger_record r "
            + "WHERE r.ledger_id = #{ledger} AND r.id > b.last_record_id AND r.id <= b.through_record_id "
            + "AND NOT EXISTS (SELECT 1 FROM ledger_record_outbox o WHERE o.record_id = r.id)) THEN 'pending' "
            + "ELSE CAST((SELECT COALESCE(MAX(o.dispatch_order), 0) FROM ledger_record_outbox o "
            + "WHERE o.ledger_id = #{ledger}) AS CHAR) END "
            + "FROM ledger_record_backfill b WHERE b.id = 1")
    String projectionRecordOrder(@Param("ledger") long ledger);
}
