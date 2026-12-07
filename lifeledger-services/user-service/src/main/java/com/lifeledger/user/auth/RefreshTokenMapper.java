package com.lifeledger.user.auth;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface RefreshTokenMapper {

    @Insert("INSERT INTO refresh_token (token_hash, user_id, expires_at) "
            + "VALUES (#{tokenHash}, #{userId}, TIMESTAMPADD(DAY, #{validDays}, CURRENT_TIMESTAMP(3)))")
    void insert(@Param("tokenHash") String tokenHash, @Param("userId") long userId, @Param("validDays") long validDays);

    @Select("SELECT user_id FROM refresh_token WHERE token_hash = #{tokenHash} "
            + "AND revoked_at IS NULL AND expires_at > CURRENT_TIMESTAMP(3) FOR UPDATE")
    Long lockActiveOwner(String tokenHash);

    @Update("UPDATE refresh_token SET revoked_at = CURRENT_TIMESTAMP(3) WHERE token_hash = #{tokenHash}")
    void revoke(String tokenHash);
}
