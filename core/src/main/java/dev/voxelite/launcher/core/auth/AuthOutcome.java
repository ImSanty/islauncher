package dev.voxelite.launcher.core.auth;

/** Resultado de un autenticador: cuenta o error tipado. */
public sealed interface AuthOutcome {

    record Success(AuthUser user) implements AuthOutcome {
    }

    record Failure(AuthError error) implements AuthOutcome {
    }

    static AuthOutcome success(AuthUser user) {
        return new Success(user);
    }

    static AuthOutcome failure(AuthError error) {
        return new Failure(error);
    }
}