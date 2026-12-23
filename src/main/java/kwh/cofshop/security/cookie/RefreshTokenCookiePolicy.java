package kwh.cofshop.security.cookie;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import kwh.cofshop.security.token.JwtTokenProvider;
import org.springframework.http.ResponseCookie;

public final class RefreshTokenCookiePolicy {

    public static final String COOKIE_NAME = "refreshToken";
    public static final String COOKIE_PATH = "/api/auth";
    public static final long MAX_AGE_SECONDS = JwtTokenProvider.REFRESH_TOKEN_TTL_SECONDS;

    private RefreshTokenCookiePolicy() {
    }

    public static ResponseCookie issue(String refreshToken, HttpServletRequest request) {
        return ResponseCookie.from(COOKIE_NAME, refreshToken)
                .httpOnly(true)
                .secure(isSecureRequest(request))
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(MAX_AGE_SECONDS)
                .build();
    }

    public static ResponseCookie expire(HttpServletRequest request) {
        return ResponseCookie.from(COOKIE_NAME, "")
                .httpOnly(true)
                .secure(isSecureRequest(request))
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(0)
                .build();
    }

    public static String extract(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (COOKIE_NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    // TLS를 프록시에서 끝내는 배포에서도 Secure 속성을 붙이기 위해 X-Forwarded-Proto까지 확인
    private static boolean isSecureRequest(HttpServletRequest request) {
        if (request.isSecure()) {
            return true;
        }
        String forwardedProto = request.getHeader("X-Forwarded-Proto");
        return forwardedProto != null && "https".equalsIgnoreCase(forwardedProto);
    }
}
