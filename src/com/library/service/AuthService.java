package com.library.service;

import com.library.dao.OperationLogDao;
import com.library.dao.UserDao;
import com.library.exception.AppException;
import com.library.util.PasswordUtil;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 身份认证与会话服务：
 * - 登录密码校验 + 连续 3 次输错自动锁定 10 分钟（统一报错文案减少账号枚举风险）；
 * - 细粒度 permissions 权限集合解析（ALL 放行全部权限）；
 * - 修改密码或管理员修改权限/禁用账号后立即吊销该用户全部旧 Token；
 * - 支持定时清理过期 Token，避免内存泄漏。
 */
public class AuthService {
    private static final int MAX_FAILED_ATTEMPTS = 3;
    private static final int LOCK_MINUTES = 10;

    public static final class SessionUser {
        public final String token;
        public final String username;
        public final String role;
        public final String permissions;
        public final Set<String> permissionSet;
        public final String readerCardNo;
        public final String displayName;
        public final LocalDateTime expiresAt;

        public SessionUser(String token, String username, String role, String permissions,
                           String readerCardNo, String displayName, LocalDateTime expiresAt) {
            this.token = token;
            this.username = username;
            this.role = role;
            this.permissions = permissions == null ? "" : permissions;
            Set<String> set = new HashSet<>();
            for (String part : this.permissions.split(",")) {
                String p = part.trim().toUpperCase();
                if (!p.isEmpty()) set.add(p);
            }
            this.permissionSet = Collections.unmodifiableSet(set);
            this.readerCardNo = readerCardNo;
            this.displayName = displayName;
            this.expiresAt = expiresAt;
        }

        public boolean isAdmin() {
            return "ADMIN".equalsIgnoreCase(role);
        }

        public boolean isSuperAdmin() {
            return isAdmin() && permissionSet.contains("ALL");
        }

        public boolean hasPermission(String permission) {
            if (permission == null || permission.isBlank()) return true;
            if (permissionSet.contains("ALL")) return true;
            return permissionSet.contains(permission.trim().toUpperCase());
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("username", username);
            m.put("role", role);
            m.put("permissions", permissions);
            m.put("isSuperAdmin", isSuperAdmin());
            m.put("readerCardNo", readerCardNo);
            m.put("displayName", displayName);
            return m;
        }
    }

    private final UserDao userDao;
    private final OperationLogDao logDao;
    private final ConcurrentHashMap<String, SessionUser> sessions = new ConcurrentHashMap<>();

    public AuthService(UserDao userDao, OperationLogDao logDao) {
        this.userDao = userDao;
        this.logDao = logDao;
    }

    public Map<String, Object> login(String username, String password) throws Exception {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw AppException.badRequest("请输入账号和密码");
        }
        String uname = username.trim();
        Map<String, Object> user = userDao.findByUsername(uname);
        if (user == null) {
            throw AppException.unauthorized("账号不存在或密码错误（连续输错 3 次将临时锁定 10 分钟）");
        }
        String status = String.valueOf(user.get("status"));
        if ("DISABLED".equals(status)) {
            throw AppException.forbidden("该账号已被管理员禁用，请联系图书馆管理员");
        }
        LocalDateTime lockedUntil = (LocalDateTime) user.get("lockedUntil");
        LocalDateTime now = LocalDateTime.now();
        if (lockedUntil != null && lockedUntil.isAfter(now)) {
            long remainMin = Math.max(1, Duration.between(now, lockedUntil).toMinutes() + 1);
            throw AppException.forbidden("连续输错密码次数过多，账号已临时锁定，请约 " + remainMin + " 分钟后再试");
        }

        String salt = String.valueOf(user.get("salt"));
        String expectedHash = String.valueOf(user.get("passwordHash"));
        if (!PasswordUtil.verifyPassword(salt, password, expectedHash)) {
            int failed = ((Number) user.get("failedAttempts")).intValue() + 1;
            if (failed >= MAX_FAILED_ATTEMPTS) {
                LocalDateTime until = now.plusMinutes(LOCK_MINUTES);
                userDao.updateLoginFailure(uname, failed, until);
                logDao.appendBestEffort(uname, String.valueOf(user.get("role")),
                        "LOGIN_LOCKED", "USER", uname,
                        "连续输错密码3次，账号临时锁定10分钟");
                throw AppException.forbidden("密码连续输错 3 次，账号已临时锁定 10 分钟");
            } else {
                userDao.updateLoginFailure(uname, failed, null);
                throw AppException.unauthorized("账号不存在或密码错误（连续输错 3 次将临时锁定 10 分钟）");
            }
        }

        userDao.resetLoginFailure(uname);
        String token = UUID.randomUUID().toString().replace("-", "");
        SessionUser session = new SessionUser(
                token,
                String.valueOf(user.get("username")),
                String.valueOf(user.get("role")),
                String.valueOf(user.get("permissions")),
                user.get("readerCardNo") == null ? null : String.valueOf(user.get("readerCardNo")),
                String.valueOf(user.get("displayName")),
                now.plusHours(12)
        );
        sessions.put(token, session);
        logDao.appendBestEffort(session.username, session.role, "LOGIN_SUCCESS", "USER", session.username, "用户登录系统");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", token);
        result.put("user", session.toMap());
        return result;
    }

    public SessionUser authenticate(String token) {
        if (token == null || token.isBlank()) {
            throw AppException.unauthorized("请先登录系统");
        }
        SessionUser session = sessions.get(token.trim());
        if (session == null || session.expiresAt.isBefore(LocalDateTime.now())) {
            if (session != null) sessions.remove(token.trim());
            throw AppException.unauthorized("登录状态已过期，请重新登录");
        }
        return session;
    }

    public void logout(String token) {
        if (token != null) {
            SessionUser removed = sessions.remove(token.trim());
            if (removed != null) {
                logDao.appendBestEffort(removed.username, removed.role, "LOGOUT", "USER", removed.username, "用户退出登录");
            }
        }
    }

    /**
     * 立即吊销指定用户的所有活跃会话 Token（用于改密、禁用、降权或权限变更）。
     */
    public int revokeUserSessions(String username) {
        if (username == null || username.isBlank()) return 0;
        int count = 0;
        for (Map.Entry<String, SessionUser> entry : sessions.entrySet()) {
            if (username.equals(entry.getValue().username)) {
                if (sessions.remove(entry.getKey(), entry.getValue())) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 清理所有已过期会话。
     */
    public int purgeExpiredSessions() {
        LocalDateTime now = LocalDateTime.now();
        int removed = 0;
        for (Map.Entry<String, SessionUser> entry : sessions.entrySet()) {
            if (entry.getValue().expiresAt.isBefore(now)) {
                if (sessions.remove(entry.getKey(), entry.getValue())) {
                    removed++;
                }
            }
        }
        return removed;
    }

    public void changePassword(SessionUser session, String oldPassword, String newPassword, String confirmPassword) throws Exception {
        if (oldPassword == null || oldPassword.isBlank() || newPassword == null || newPassword.isBlank()) {
            throw AppException.badRequest("原密码和新密码不能为空");
        }
        if (newPassword.length() < 6) {
            throw AppException.badRequest("新密码长度不能少于 6 位");
        }
        if (confirmPassword != null && !confirmPassword.isEmpty() && !newPassword.equals(confirmPassword)) {
            throw AppException.badRequest("两次输入的新密码不一致");
        }
        Map<String, Object> user = userDao.findByUsername(session.username);
        if (user == null) {
            throw AppException.notFound("用户不存在");
        }
        if (!PasswordUtil.verifyPassword(String.valueOf(user.get("salt")), oldPassword, String.valueOf(user.get("passwordHash")))) {
            throw AppException.badRequest("原密码不正确");
        }
        String newSalt = PasswordUtil.generateSalt();
        String newHash = PasswordUtil.hashPassword(newSalt, newPassword);
        userDao.updatePassword(session.username, newSalt, newHash);
        // 改密后立即吊销该用户所有旧会话 Token，要求重新登录
        revokeUserSessions(session.username);
        logDao.appendBestEffort(session.username, session.role, "CHANGE_PASSWORD", "USER", session.username, "修改个人登录密码并吊销旧会话");
    }
}
