package dev.pdfrag;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    public AuthController(JdbcClient jdbc, PasswordEncoder passwords, JwtEncoder encoder) {
        this.jdbc=jdbc; this.passwords=passwords; this.encoder=encoder;
    }
    public record Credentials(String name, String email, String password) {}

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String,Object> register(@RequestBody Credentials body) {
        validate(body, true);
        String email=body.email().trim().toLowerCase();
        if (jdbc.sql("SELECT count(*) FROM app_users WHERE email = ?").param(email).query(Long.class).single() > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists.");
        String id=UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO app_users(id, name, email, password_hash) VALUES (?, ?, ?, ?)")
            .params(id, body.name().trim(), email, passwords.encode(body.password())).update();
        return token(id, body.name().trim(), email);
    }

    @PostMapping("/login")
    public Map<String,Object> login(@RequestBody Credentials body) {
        if (body.email()==null || body.password()==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Email and password are required.");
        var rows=jdbc.sql("SELECT id, name, email, password_hash FROM app_users WHERE email = ?")
            .param(body.email().trim().toLowerCase()).query((rs,n)->new UserRow(rs.getString("id"),rs.getString("name"),rs.getString("email"),rs.getString("password_hash"))).list();
        if (rows.isEmpty() || !passwords.matches(body.password(), rows.get(0).hash()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Email or password is incorrect.");
        UserRow u=rows.get(0); return token(u.id(),u.name(),u.email());
    }
    private void validate(Credentials b, boolean signup) {
        if (b==null || b.email()==null || !b.email().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || b.password()==null || b.password().length()<8 || (signup && (b.name()==null || b.name().isBlank())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Enter a valid name and email, and a password of at least 8 characters.");
    }
    private Map<String,Object> token(String id,String name,String email) {
        Instant now=Instant.now();
        JwtClaimsSet claims=JwtClaimsSet.builder().issuer("pdf-rag").subject(id).issuedAt(now).expiresAt(now.plusSeconds(86400)).claim("name",name).claim("email",email).build();
        String value=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims)).getTokenValue();
        return Map.of("token",value,"user",Map.of("id",id,"name",name,"email",email));
    }
    private record UserRow(String id,String name,String email,String hash) {}
}
