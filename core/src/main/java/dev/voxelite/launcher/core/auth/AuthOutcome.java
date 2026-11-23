package dev.voxelite.launcher.core.auth;

/** Resultado de un autenticador: cuenta, error tipado, o 2FA pendiente (AZauth). */
public sealed interface AuthOutcome {

    record Success(AuthUser user) implements AuthOutcome {
    }

    record Failure(AuthError error) implements AuthOutcome {
    }

    /** AZauth `{ A2F: true }`: la UI debe pedir el código y volver a llamar. */
    record A2F() implements AuthOutcome {
    }

    static AuthOutcome success(AuthUser user) {
        return new Success(user);
    }

    static AuthOutcome failure(AuthError error) {
        return new Failure(error);
    }

    static AuthOutcome a2f() {
        return new A2F();
    }
}
