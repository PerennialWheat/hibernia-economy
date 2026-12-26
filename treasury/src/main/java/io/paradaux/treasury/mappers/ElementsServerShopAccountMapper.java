package io.paradaux.treasury.mappers;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Per-shop Treasury account assignments for Elements server shops. */
@Mapper
public interface ElementsServerShopAccountMapper {

    @Select("SELECT account_id FROM elements_server_shop_account WHERE shop_id = #{shopId}")
    Integer findAccountId(@Param("shopId") String shopId);

    @Insert("""
            INSERT INTO elements_server_shop_account (shop_id, account_id)
            VALUES (#{shopId}, #{accountId})
            ON DUPLICATE KEY UPDATE account_id = VALUES(account_id)
            """)
    void upsert(@Param("shopId") String shopId, @Param("accountId") int accountId);

    @Delete("DELETE FROM elements_server_shop_account WHERE shop_id = #{shopId} AND account_id = #{accountId}")
    int deleteMatching(@Param("shopId") String shopId, @Param("accountId") int accountId);

    @Delete("DELETE FROM elements_server_shop_account WHERE shop_id = #{shopId}")
    void delete(@Param("shopId") String shopId);
}
