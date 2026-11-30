package com.example.propertyauction.common.persistence;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DatabaseClock {
    @Select("SELECT NOW(6)")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    LocalDateTime now();
}
