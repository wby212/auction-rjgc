package com.example.propertyauction.auth.persistence;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper 
public interface AppUserMapper {
    @Select("""
            SELECT id, username, password_hash AS passwordHash, role,
                   failed_login_attempts AS failedLoginAttempts, login_locked_until AS loginLockedUntil
            FROM app_user
            WHERE username = #{username}
            FOR UPDATE
            """)
    AppUser lockByUsername(@Param("username") String username);

    @Update("""
            UPDATE app_user
            SET failed_login_attempts = #{attempts}, login_locked_until = #{lockedUntil,jdbcType=TIMESTAMP}
            WHERE id = #{userId}
            """)
    void updateLoginState(@Param("userId") long userId, @Param("attempts") int attempts,
                          @Param("lockedUntil") LocalDateTime lockedUntil);

    @Select("SELECT username FROM app_user WHERE id = #{userId}")
    String findUsernameById(@Param("userId") long userId);

    @Insert("""
            INSERT INTO app_user (username, password_hash, role)
            VALUES (#{username}, #{passwordHash}, #{role})
            """)
    int addUser(@Param("username") String username, @Param("passwordHash") String passwordHash,
                @Param("role") String role);
}
