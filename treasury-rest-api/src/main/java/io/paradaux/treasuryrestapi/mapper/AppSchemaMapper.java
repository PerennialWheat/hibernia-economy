package io.paradaux.treasuryrestapi.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Whether the developer app tables (V82) exist. Reads no V82 table. */
@Mapper
public interface AppSchemaMapper {

    /** developer_app_webhook is the last table V82 creates that the feature reads. */
    @Select("SELECT COUNT(*) > 0 FROM information_schema.tables "
            + "WHERE table_schema = DATABASE() AND table_name = 'developer_app_webhook'")
    boolean tablesPresent();
}
