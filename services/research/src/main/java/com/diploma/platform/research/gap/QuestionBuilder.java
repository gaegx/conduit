package com.diploma.platform.research.gap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.diploma.platform.research.GapCode;
import com.diploma.platform.research.ResearchQuestion;

import org.springframework.stereotype.Component;

@Component
public class QuestionBuilder {

    public List<ResearchQuestion> build(List<DetectedGap> gaps) {
        List<ResearchQuestion> questions = new ArrayList<>();
        int index = 1;
        for (DetectedGap gap : gaps) {
            questions.add(toQuestion(gap, index++));
        }
        return List.copyOf(questions);
    }

    private ResearchQuestion toQuestion(DetectedGap gap, int index) {
        String id = "q_" + gap.code().name().toLowerCase(Locale.ROOT) + "_" + index;
        return switch (gap.code()) {
            case BASE_URL_MISSING -> text(id, gap, "Укажите base URL API (https://…)", "api.baseUrl");
            case WSS_URL_MISSING -> text(id, gap, "Укажите WebSocket URL (wss://…)", "wssUrl");
            case AUTH_SECRET_REF -> text(id, gap, "Укажите имя секрета (secretRef) для auth", "credentialsHints.secretRef");
            case REQUIRED_PARAM -> text(
                    id,
                    gap,
                    "Укажите значение обязательного параметра " + gap.detail(),
                    "paramsHints." + gap.detail());
            case POLLING_INTERVAL -> text(
                    id,
                    gap,
                    "Как часто опрашивать источник? Например 60s или 5m",
                    "pollingIntervalHint");
            case WS_CHANNEL -> text(id, gap, "Укажите WebSocket channel / message type", "wsChannel");
            case TRANSPORT_AMBIGUOUS -> choice(
                    id,
                    gap,
                    "Документация допускает HTTP polling и WebSocket. Что собираем?",
                    gap.options().isEmpty() ? List.of("http", "websocket") : gap.options(),
                    "transportHint");
            case OPERATION_AMBIGUOUS, SOURCE_AMBIGUOUS -> choice(
                    id,
                    gap,
                    gap.detail() == null || gap.detail().isBlank()
                            ? "Выберите нужную operation / источник"
                            : gap.detail(),
                    gap.options(),
                    gap.code() == GapCode.OPERATION_AMBIGUOUS ? "selectedOperationId" : "openapiUrl");
            case NO_CONNECTOR_CANDIDATE -> choice(
                    id,
                    gap,
                    "Нет явного polling/websocket кандидата. Какой transport нужен?",
                    List.of("http", "websocket"),
                    "transportHint");
            case LOW_CONFIDENCE, CRITIC_FIXABLE -> text(
                    id,
                    gap,
                    gap.detail() == null || gap.detail().isBlank()
                            ? "Уточните intent или недостающие поля API"
                            : gap.detail(),
                    "userIntent");
        };
    }

    private static ResearchQuestion text(String id, DetectedGap gap, String prompt, String field) {
        return new ResearchQuestion(
                id,
                gap.code(),
                "text",
                prompt,
                null,
                null,
                true,
                new ResearchQuestion.Target(field));
    }

    private static ResearchQuestion choice(
            String id,
            DetectedGap gap,
            String prompt,
            List<String> options,
            String field) {
        return new ResearchQuestion(
                id,
                gap.code(),
                "choice",
                prompt,
                options,
                null,
                true,
                new ResearchQuestion.Target(field));
    }
}
