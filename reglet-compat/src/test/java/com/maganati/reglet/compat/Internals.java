package com.maganati.reglet.compat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

/** Package-private types of the format modules (C# InternalsVisibleTo) and the shared test certificate. */
final class Internals {
    private Internals() {}

    /** Calls a static method of a package-private class; an exception of the method is thrown as it is. */
    static Object call(String className, String method, Object... arguments) {
        try {
            for (Method candidate : Class.forName(className).getDeclaredMethods()) {
                if (candidate.getName().equals(method) && candidate.getParameterCount() == arguments.length) {
                    candidate.setAccessible(true);
                    return candidate.invoke(null, arguments);
                }
            }
            throw new IllegalArgumentException("No method " + className + "." + method);
        } catch (InvocationTargetException exception) {
            if (exception.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(exception.getCause());
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Creates an instance of a package-private class through its constructor with this many arguments. */
    static Object construct(String className, Object... arguments) {
        try {
            for (java.lang.reflect.Constructor<?> candidate : Class.forName(className).getDeclaredConstructors()) {
                if (candidate.getParameterCount() == arguments.length) {
                    candidate.setAccessible(true);
                    return candidate.newInstance(arguments);
                }
            }
            throw new IllegalArgumentException("No constructor " + className + " with " + arguments.length + " arguments");
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Calls a parameterless method (a record accessor, for example) of an instance of a package-private class. */
    static Object get(Object instance, String method) {
        try {
            Method accessor = instance.getClass().getDeclaredMethod(method);
            accessor.setAccessible(true);
            return accessor.invoke(instance);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Reads a static field of a class (C# internal, Java private or package-private). */
    static Object field(String className, String name) {
        try {
            java.lang.reflect.Field field = Class.forName(className).getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static byte[] resource(String name) {
        try (InputStream input = Internals.class.getResourceAsStream("/compat/" + name)) {
            if (input == null) {
                throw new IllegalStateException("Missing test resource " + name);
            }
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** The self-signed RSA test certificate (CN=Reglet Test) the C# checks create with CertificateRequest. */
    static X509Certificate certificate() {
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(resource("cert.der")));
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static PrivateKey key() {
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(resource("key.der")));
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
