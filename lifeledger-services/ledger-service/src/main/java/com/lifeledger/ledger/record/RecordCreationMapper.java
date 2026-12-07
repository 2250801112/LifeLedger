package com.lifeledger.ledger.record;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface RecordCreationMapper {

    // A duplicate waits for the first transaction to commit or roll back while holding the same key lock.
    @Insert("INSERT INTO ledger_record_creation (owner_id, ledger_id, request_key, request_hash) "
            + "VALUES (#{owner}, #{ledger}, #{key}, #{hash}) ON DUPLICATE KEY UPDATE request_key = request_key")
    void claim(@Param("owner") long owner, @Param("ledger") long ledger, @Param("key") String key,
               @Param("hash") String hash);

    @Select("SELECT request_hash, response_json FROM ledger_record_creation "
            + "WHERE owner_id = #{owner} AND ledger_id = #{ledger} AND request_key = #{key} FOR UPDATE")
    @ConstructorArgs({@Arg(column = "request_hash", javaType = String.class),
            @Arg(column = "response_json", javaType = String.class)})
    Creation find(@Param("owner") long owner, @Param("ledger") long ledger, @Param("key") String key);

    @Update("UPDATE ledger_record_creation SET response_json = #{response} "
            + "WHERE owner_id = #{owner} AND ledger_id = #{ledger} AND request_key = #{key}")
    void complete(@Param("owner") long owner, @Param("ledger") long ledger, @Param("key") String key,
                  @Param("response") String response);

    @Getter
    @AllArgsConstructor
    class Creation {
        private final String hash;
        private final String response;
    }
}
