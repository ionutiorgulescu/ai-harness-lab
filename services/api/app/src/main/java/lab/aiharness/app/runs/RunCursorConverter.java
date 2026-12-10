package lab.aiharness.app.runs;

import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/**
 * Lets a controller take a {@link RunCursor} as a request parameter, like a NestJS pipe that
 * parses a query value: text that isn't a cursor fails the conversion, which Spring answers with a
 * 400 problem response before the controller runs.
 */
@Component
class RunCursorConverter implements Converter<String, RunCursor> {

    @Override
    public RunCursor convert(String source) {
        return RunCursor.decode(source);
    }
}
