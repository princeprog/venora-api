package com.venora.api.shared.json;

import java.time.LocalTime;
import java.time.format.DateTimeParseException;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.module.SimpleModule;

/**
 * Local times travel as {@code HH:mm}. {@code 24:00} means midnight at the end of the day and maps to
 * {@link LocalTime#MAX}, which the PostgreSQL driver stores as {@code 24:00}.
 */
@Configuration(proxyBeanMethods = false)
public class TimeJson {

	@Bean
	JacksonModule localTimeModule() {
		SimpleModule module = new SimpleModule("venora-local-time");
		module.addSerializer(LocalTime.class, new ValueSerializer<>() {
			@Override
			public void serialize(LocalTime value, JsonGenerator gen, SerializationContext ctxt) {
				gen.writeString(format(value));
			}
		});
		module.addDeserializer(LocalTime.class, new ValueDeserializer<>() {
			@Override
			public LocalTime deserialize(JsonParser p, DeserializationContext ctxt) {
				String text = p.getValueAsString();
				try {
					return parse(text);
				}
				catch (DateTimeParseException | NullPointerException ex) {
					throw InvalidFormatException.from(p, "Use a time such as 07:30 or 24:00.", text, LocalTime.class);
				}
			}
		});
		return module;
	}

	public static String format(LocalTime time) {
		if (time.equals(LocalTime.MAX)) {
			return "24:00";
		}
		return time.getSecond() == 0 && time.getNano() == 0 ? "%02d:%02d".formatted(time.getHour(), time.getMinute())
				: time.toString();
	}

	public static LocalTime parse(String text) {
		String value = text.strip();
		return value.equals("24:00") || value.equals("24:00:00") ? LocalTime.MAX : LocalTime.parse(value);
	}

}
