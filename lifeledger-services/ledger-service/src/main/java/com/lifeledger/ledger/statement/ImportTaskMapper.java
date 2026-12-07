package com.lifeledger.ledger.statement;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface ImportTaskMapper extends BaseMapper<ImportTask> {

    @Select("SELECT task.* FROM ledger_import_task task "
            + "WHERE task.id = #{id} AND EXISTS (SELECT 1 FROM ledger_book book "
            + "WHERE book.id = task.ledger_id AND book.owner_id = #{owner}) FOR UPDATE")
    ImportTask selectOwnedForUpdate(@Param("owner") long owner, @Param("id") long id);
}
