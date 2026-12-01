package com.example.propertyauction.auth.persistence;

import org.apache.ibatis.annotations.Insert;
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

    @Insert("""
            INSERT INTO app_user (username, password_hash, role)
            VALUES (#{username}, #{passwordHash}, #{role})
            """)
    int addUser(@Param("username") String username, @Param("passwordHash") String passwordHash,
                @Param("role") String role);
}
