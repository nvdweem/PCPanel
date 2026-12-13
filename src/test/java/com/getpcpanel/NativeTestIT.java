package com.getpcpanel;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.not;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import io.quarkus.test.junit.QuarkusIntegrationTest;

/**
 * Runs against the built native binary (failsafe, {@code mvn verify -Pnative}). These tests catch
 * native-image-only regressions that JVM-mode unit tests cannot see, such as a JNA binding or a REST
 * DTO that works on the JVM and is not registered for the image.
 */
@QuarkusIntegrationTest
public class NativeTestIT {
    @Test
    public void overlayEndpointResponds() {
        given().when().get("/api/overlay").then().statusCode(200);
    }

    /**
     * The overlay is drawn with GDI+ through JNA, and the font list is the cheapest call that goes all the way into
     * it: the library loads, its proxy and by-reference types are registered, and it answers. A binding that does
     * not work in the image makes {@code OverlayResource.fonts()} return an empty list, which fails here.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    public void fontEnumerationProvesGdiPlusLoads() {
        given()
                .when().get("/api/overlay/fonts")
                .then().statusCode(200)
                .body("size()", greaterThan(0));
    }

    /**
     * Serializes the {@code PlatformInfo} record, which is always populated regardless of hardware. A
     * record reached only through a REST return type is exactly the shape that throws
     * {@code MissingReflectionRegistrationError} in the image while working in JVM/dev, so asserting a
     * real field is non-blank proves Jackson could actually read it reflectively.
     */
    @Test
    public void platformInfoSerialises() {
        given()
                .when().get("/api/platform")
                .then().statusCode(200)
                .body("os", not(emptyOrNullString()));
    }

    /**
     * The DTO-list endpoints. These are where the native reflection gap bites: a {@code List<SomeDto>}
     * also needs {@code SomeDto[]} registered, because Jackson instantiates that array reflectively per
     * collection.
     *
     * <p>Only the status is asserted, deliberately. Every one of these lists is sourced from
     * {@link com.getpcpanel.integration.volume.platform.ISndCtrl}, which degrades to a no-op on a
     * headless CI runner, so none of them can be relied on to be non-empty here — and an <em>empty</em>
     * list never instantiates the array, so it cannot prove the array form is registered. What this does
     * catch is every other native-only failure on these paths (an unregistered element record, a missing
     * Jackson {@code StdSerializer} for a field type, a platform bean that fails to resolve in the
     * image), and it catches the array gap too on any runner that does have audio state.
     *
     * <p>Serialization of a <em>populated</em> instance of every one of these DTOs is already covered at
     * unit level by {@code RestDtoSerializationSmokeTest}, which builds non-empty collections on purpose.
     * What only a native IT adds is the real image: that the registrations actually resolve and the
     * platform beans wire up in a binary with no runtime reflection to fall back on.
     */
    @Test
    public void dtoListEndpointsSerialise() {
        for (var path : List.of("/api/processes",
                "/api/audio/devices", "/api/audio/devices/output", "/api/audio/devices/input",
                "/api/audio/sessions", "/api/audio/applications")) {
            given().when().get(path).then().statusCode(200);
        }
    }
}
