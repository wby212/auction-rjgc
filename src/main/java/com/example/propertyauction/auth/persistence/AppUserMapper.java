package com.example.propertyauction.auth.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper 
public interface AppUserMapper {
    @Select ("""
        Select id, username, password_hash As passwordHash, role
        From app_user
        Where username = #{username};
    """)
    AppUser findByUsername(@Param("username") String username);

    @Select("SELECT username FROM app_user WHERE id = #{userId}")
    String findUsernameById(@Param("userId") long userId);
}
