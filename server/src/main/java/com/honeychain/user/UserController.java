package com.honeychain.user;

import com.honeychain.user.UserDtos.Profile;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me")
public class UserController {

    private final UserService service;

    public UserController(UserService service) {
        this.service = service;
    }

    @GetMapping
    public Profile me(@AuthenticationPrincipal Jwt jwt) {
        return service.me(subject(jwt), email(jwt));
    }

    @PutMapping
    public Profile update(@AuthenticationPrincipal Jwt jwt, @RequestBody Map<String, Object> body) {
        return service.update(subject(jwt), body);
    }

    private static String subject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return jwt.getSubject();
    }

    private static String email(Jwt jwt) {
        if (jwt == null) {
            return null;
        }
        Object email = jwt.getClaims().get("email");
        return email == null ? null : String.valueOf(email);
    }
}
