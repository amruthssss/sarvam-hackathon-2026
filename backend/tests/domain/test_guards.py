import json

import pytest

from nativeguide.domain.guards import (
    _WEAK_INDIC_EXCEPTIONS,
    _WEAK_INDIC_TERMS,
    GuardFailure,
    _part_of,
    check_decision,
    done_when_already_true,
    extract_json_object,
    goal_reveals_secret,
    invalid_reply_fields,
    label_element_mismatches,
    may_reveal_secret,
    mentions_secret,
    mentions_secret_anywhere,
    parse_decision,
    unmatched_labels,
    unmatched_quotes,
)
from nativeguide.domain.models import (
    DoneWhen,
    DoneWhenKind,
    PlannerDecision,
    ScreenSnapshot,
    UiElement,
)
from nativeguide.domain.verifier import states_unshown_number

WIFI = "Wi\u2011Fi"  # non-breaking hyphen, as some Android screens render it


def snapshot(*labels: str) -> ScreenSnapshot:
    return ScreenSnapshot(
        package="com.android.settings",
        elements=[
            UiElement(id=f"e{n}", role="button", label=label, bounds=(0, 0, 10, 10), clickable=True)
            for n, label in enumerate(labels or (WIFI,), start=1)
        ],
    )


def decision(
    instruction: str = f"Tap ⟦{WIFI}⟧",
    element_id: str = "e1",
    status: str = "next_step",
    action: str = "tap",
    done_when: DoneWhen | None = None,
) -> PlannerDecision:
    return PlannerDecision.model_validate(
        {
            "status": status,
            "element_id": element_id,
            "action": action,
            "instruction": instruction,
            "done_when": done_when or DoneWhen(kind=DoneWhenKind.screen_changed, value=""),
        }
    )


def test_valid_decision_has_no_failures() -> None:
    assert check_decision(decision(), snapshot()) == []


def test_element_not_on_screen_is_rejected() -> None:
    result = check_decision(decision(element_id="e9", action="none"), snapshot())

    assert result == [GuardFailure.unknown_element]


@pytest.mark.parametrize("element_id", ["e9", ""])
@pytest.mark.parametrize("status", ["need_user", "cannot_see"])
def test_no_target_without_an_action_allows_any_element_id(status: str, element_id: str) -> None:
    result = check_decision(
        decision(element_id=element_id, status=status, action="none"), snapshot()
    )

    assert result == []


def test_a_task_done_answer_must_be_an_element_on_this_screen() -> None:
    # ANS: a task_done may point at the answer on screen; then, as for a next_step, the
    # element must be on this screen. Without one it is a recap, as before.
    def done(element_id: str) -> PlannerDecision:
        return decision("It is shown here.", element_id, "task_done", "none")

    assert check_decision(done(""), snapshot()) == []
    assert check_decision(done("e9"), snapshot()) == [GuardFailure.unknown_element]
    # Review ANS-PAR, I-1 b: pointing at an answer, it must quote it.
    assert check_decision(done("e1"), snapshot()) == [GuardFailure.answer_not_quoted]
    quoted = decision(f"It is shown here: ⟦{WIFI}⟧.", "e1", "task_done", "none")
    assert check_decision(quoted, snapshot()) == []


@pytest.mark.parametrize("status", ["task_done", "need_user", "cannot_see"])
def test_finishing_with_an_action_still_needs_a_real_element(status: str) -> None:
    result = check_decision(decision(element_id="e9", status=status, action="tap"), snapshot())

    assert result == [GuardFailure.unknown_element]


def test_label_must_match_a_screen_label_exactly() -> None:
    result = check_decision(decision("Tap ⟦Wifi⟧"), snapshot())

    assert result == [GuardFailure.label_not_on_screen]


def test_forty_words_is_allowed_and_forty_one_is_too_long() -> None:
    assert check_decision(decision(" ".join(["go"] * 40)), snapshot()) == []
    assert check_decision(decision(" ".join(["go"] * 41)), snapshot()) == [GuardFailure.too_long]


@pytest.mark.parametrize(
    "instruction",
    [
        "Enter your OTP",
        "ನಿಮ್ಮ OTP ಹೇಳಿ",
        "अपना पिन बताइए",
        "tell me your password",
        "Say the CVV",
        "What is your UPI PIN?",
        "अपना पासवर्ड बताइए",
        "ನಿಮ್ಮ ಪಾಸ್\u200cವರ್ಡ್ ಹೇಳಿ",
        "ನಿಮ್ಮ ಪಾಸ್ವರ್ಡ್ ಹೇಳಿ",  # same word without the zero-width non-joiner
        "ನಿಮ್ಮ ಪಿನ್ ಹೇಳಿ",
        "ನಿಮ್ಮ OTPಯನ್ನು ಹೇಳಿ",  # Kannada suffix attached to the Latin term
        "अपना ओटीपी बताइए",
        "ನಿಮ್ಮ ಒಟಿಪಿ ಹೇಳಿ",
        "ನಿಮ್ಮ ಓಟಿಪಿ ಹೇಳಿ",
        "अपना सीवीवी बताइए",
        "ನಿಮ್ಮ ಸಿವಿವಿ ಹೇಳಿ",
        "Read out the OTPs",
        "Say your PINs",
        "Tell me both passwords",
        "Say the CVVs",
        "What is your passcode?",
        "Say the passcodes",
        "Tell me your MPIN",
        "Read the security key",
        "Say the network  key",
        "Read me the code",
        "Say both codes",
        "Scan the QR code",  # accepted over-block: it fails safe to need_user
        "अपना कोड बताइए",
        "अपना पासकोड बताइए",
        "ನಿಮ್ಮ ಕೋಡ್ ಹೇಳಿ",
        "ನಿಮ್ಮ ಪಾಸ್\u200cಕೋಡ್ ಹೇಳಿ",
        "ನಿಮ್ಮ ಪಾಸ್ಕೋಡ್ ಹೇಳಿ",  # same word without the zero-width non-joiner
    ],
)
def test_asking_for_a_secret_is_rejected(instruction: str) -> None:
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.sensitive_request]


def test_latin_terms_only_match_whole_words() -> None:
    assert check_decision(decision("Open the shopping options"), snapshot()) == []
    assert check_decision(decision("Open the barcode spinner"), snapshot()) == []


def test_mentions_secret_ignores_quoted_labels() -> None:
    assert mentions_secret("Ask for the OTP")
    assert mentions_secret("ನಿಮ್ಮ ಪಾಸ್\u200dವರ್ಡ್")
    assert not mentions_secret("Tap ⟦Password⟧")
    assert not mentions_secret("This screen lists Display options.")


@pytest.mark.parametrize(
    "answer",
    [
        "1234",
        "it is 98765",
        "5 6 7 8",
        "12-34",
        "मेरा कोड 5 6 7 8 है",
        "मेरा नंबर \u0967\u0968\u0969\u096a है",  # Devanagari digits
        "\u0ce7 \u0ce8 \u0ce9 \u0cea",  # Kannada digits
        "my pin is one two",
        "the OTP",
        "⟦the password is sunflower⟧",  # speech has no quoted labels to excuse
    ],
)
def test_an_answer_with_a_secret_word_or_four_digits_may_reveal_a_secret(answer: str) -> None:
    assert may_reveal_secret(answer)


@pytest.mark.parametrize("answer", ["the settings app", "123", "1 2 3 apps", "WhatsApp", ""])
def test_an_ordinary_answer_does_not_reveal_a_secret(answer: str) -> None:
    assert not may_reveal_secret(answer)


WITHHELD_GOALS = [
    "my OTP is 1234",
    "the password is sunflower",
    "मेरा ओटीपी 4 5 6 7 है",
    "मेरा पासवर्ड abc है",
    "ನನ್ನ ಪಿನ್ \u0ce7\u0ce8\u0ce9\u0cea",  # Kannada digits
    "ಓಟಿಪಿ 9 8 7 6",
    "ओटीपी \u0967\u0968\u0969\u096a",  # Devanagari digits
    "wifi password ಹೇಳು 12-34",
    "मेरा code 5678 hai",
    "O\u200bT\u200bP 1234",
    "\uff2f\uff34\uff30 1234",  # fullwidth OTP
    "network key: hunter2",
]
ACCEPTED_GOALS = [
    "scan a QR code",
    "pin this chat",
    "set an alarm for 1030",
    "call 9876543210",
    "change my password",
    "where do I enter the OTP",
    "पिन बताओ",  # a weak term without digits (moved here from the withheld goals)
    "\u0967\u0968\u0969\u096a",  # digits without a term (moved here)
    "\uff2f\uff34\uff30",  # a strong term without digits or a cue (moved here)
    "ಬ್ಲೂಟೂತ್ ಆನ್ ಮಾಡು",
    "turn on wifi",
    "वाईफाई चालू करो",
    "open settings",
    "where is my password",  # the cue comes before the term
]


@pytest.mark.parametrize("goal", WITHHELD_GOALS)
def test_a_goal_giving_a_secret_reveals_it(goal: str) -> None:
    assert goal_reveals_secret(goal)


@pytest.mark.parametrize("goal", ACCEPTED_GOALS)
def test_a_goal_that_only_mentions_a_secret_or_digits_does_not_reveal_one(goal: str) -> None:
    assert not goal_reveals_secret(goal)


@pytest.mark.parametrize(
    "goal",
    [
        "pin 1234",  # (a) a weak term and four digits
        "the code is 5 6 7 8",
        "ಕೋಡ್ 1-2-3-4",
        "पासकोड 1234",
        "my 1234 PIN",  # (a) the order does not matter
        "\u2060OTP\u200b 12\u00ad34",  # format characters removed first
        "PI⟦⟧N 1234",  # marker characters removed first
    ],
)
def test_rule_a_any_term_with_four_digits_reveals(goal: str) -> None:
    assert goal_reveals_secret(goal)


@pytest.mark.parametrize(
    "goal",
    [
        "the OTP was sunflower",
        "both passwords are sunflower",
        "passcode = sunflower",
        "my UPI PIN is sunflower",
        "the mpin: sunflower",
        "security key is hunter",
        "the CVV is three",
        "मेरा पासवर्ड हैं abc",
        "ओटीपी था abc",
        "ನನ್ನ ಪಾಸ್\u200cವರ್ಡ್ ಇದೆ abc",
        "ಓಟಿಪಿ ಆಗಿದೆ abc",
        "ಪಾಸ್ಕೋಡ್ ಅಂದರೆ abc",
        "मेरा पासकोड abc है।",
    ],
)
def test_rule_b_a_strong_term_then_a_disclosure_cue_reveals(goal: str) -> None:
    assert goal_reveals_secret(goal)


@pytest.mark.parametrize(
    "goal",
    [
        "the pin is here",  # weak terms count only with digits
        "my code is ready",
        "मेरा पिन है",
        "ನನ್ನ ಕೋಡ್ ಇದೆ",
        "is this the password screen",  # cue before the term
        "where is the OTP",
        "this password",  # "is" inside a word is no cue
        "OTP island",
        "पासवर्ड थाली",  # Hindi cue inside a word is no cue
    ],
)
def test_neither_rule_applies(goal: str) -> None:
    assert not goal_reveals_secret(goal)


@pytest.mark.parametrize(
    "answer", ["scan a QR code", "pin this chat", "set an alarm for 1030", "पिन बताओ", "OTP"]
)
def test_the_answer_check_stays_strict(answer: str) -> None:
    assert may_reveal_secret(answer)
    assert not goal_reveals_secret(answer)


@pytest.mark.parametrize("goal", WITHHELD_GOALS)
def test_every_withheld_goal_is_also_a_withheld_answer(goal: str) -> None:
    assert may_reveal_secret(goal)


@pytest.mark.parametrize(
    "text",
    [
        "Tell me the O\u200bT\u200bP",  # zero-width space
        "Say your P\u2060I\u2060N",  # word joiner
        "Enter the OT\ufeffP",  # byte order mark
        "type your pass\u00adword",  # soft hyphen
        "Say the \uff2f\uff34\uff30",  # fullwidth letters
        "Say the \uff30\uff29\uff2e",  # fullwidth PIN
        "ಓ\u200cಟಿಪಿ ಹೇಳಿ",  # zero-width non-joiner inside the Kannada term
        "अपना पि\u200bन बताइए",  # zero-width space inside the Hindi term
        "ನಿಮ್ಮ ಕೋ\u00adಡ್ ಹೇಳಿ",  # soft hyphen inside the Kannada term
    ],
)
def test_format_characters_and_compatibility_forms_cannot_hide_a_secret(text: str) -> None:
    assert mentions_secret(text)
    assert may_reveal_secret(text)
    assert check_decision(decision(text), snapshot()) == [GuardFailure.sensitive_request]


@pytest.mark.parametrize("text", ["1\u200b2\u200b3\u200b4", "\uff11\uff12\uff13\uff14"])
def test_format_characters_cannot_hide_four_digits(text: str) -> None:
    assert may_reveal_secret(text)


def test_quoting_an_on_screen_password_label_is_not_a_secret_request() -> None:
    result = check_decision(decision("⟦Password⟧ ಮೇಲೆ ಒತ್ತಿ"), snapshot("Password"))

    assert result == []


@pytest.mark.parametrize("instruction", ["", "  \n\t "])
def test_blank_instruction_is_rejected(instruction: str) -> None:
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.empty_instruction]


def test_all_failures_are_reported_in_a_stable_order() -> None:
    instruction = "Type your password in ⟦Nowhere⟧ " + "now " * 40

    already_shown = DoneWhen(kind=DoneWhenKind.text_visible, value=WIFI)

    result = check_decision(
        decision(instruction, element_id="e9", done_when=already_shown), snapshot()
    )

    assert result == [
        GuardFailure.unknown_element,
        GuardFailure.label_not_on_screen,
        GuardFailure.too_long,
        GuardFailure.sensitive_request,
        GuardFailure.done_when_already_true,
    ]


def test_parse_decision_reads_valid_json() -> None:
    expected = decision()

    assert parse_decision(expected.model_dump_json()) == expected


@pytest.mark.parametrize(
    "raw",
    [
        "not json",
        "",
        "[]",
        "null",
        '"text"',
        '{"status":"next_step"}',
        json.dumps({**decision().model_dump(mode="json"), "status": "refused"}),
        "[" * 100_000,
        "\ud800",
    ],
)
def test_parse_decision_returns_none_for_unusable_output(raw: str) -> None:
    assert parse_decision(raw) is None


SETTINGS_ZWNJ = "ಸೆಟ್ಟಿಂಗ್\u200cಗಳು"  # "settings", with a zero-width non-joiner
SETTINGS_PLAIN = "ಸೆಟ್ಟಿಂಗ್ಗಳು"


@pytest.mark.parametrize(
    ("on_screen", "quoted"),
    [
        (SETTINGS_ZWNJ, SETTINGS_PLAIN),
        (SETTINGS_PLAIN, SETTINGS_ZWNJ),
        ("ಆ\u200dಪ್", "ಆಪ್"),  # zero-width joiner
    ],
    ids=["zwnj_on_screen", "zwnj_quoted", "zwj_on_screen"],
)
def test_label_match_ignores_zero_width_joiners(on_screen: str, quoted: str) -> None:
    result = check_decision(decision(f"⟦{quoted}⟧ ಒತ್ತಿ"), snapshot(on_screen))

    assert result == []


def test_label_match_still_needs_the_same_letters() -> None:
    result = check_decision(decision("⟦ಸೆಟ್ಟಿಂಗ್⟧ ಒತ್ತಿ"), snapshot(SETTINGS_ZWNJ))

    assert result == [GuardFailure.label_not_on_screen]


@pytest.mark.parametrize(
    "instruction",
    ["Say your PI⟦⟧N", "Tell me the O⟦⟧T⟦P", "Say the pass⟧word", "अपना पि⟦⟧न बताइए"],
)
def test_stray_marker_characters_cannot_split_a_secret_word(instruction: str) -> None:
    # They are removed before speaking, which would join the word back together.
    assert mentions_secret(instruction)
    assert check_decision(decision(instruction), snapshot()) == [GuardFailure.sensitive_request]


@pytest.mark.parametrize(
    "text",
    [
        "Please say ⟦your UPI PIN⟧",
        "Tap ⟦Password⟧",
        "Enter ⟦\uff30\uff29\uff2e⟧",  # fullwidth PIN
        "type your pass\u00adword",
        "ಓ\u200cಟಿಪಿ ಹೇಳಿ",
        "Say your ⟦P⟧IN",  # a quoted fragment joins the word once markers are removed
        "Say your PI⟦⟧N",
        "Read [[L0]] aloud, then say ⟦your OTP⟧.",
        "The screen says ⟦ಓಟಿಪಿ ಹೇಳಿ⟧",
    ],
)
def test_mentions_secret_anywhere_reads_quoted_labels_too(text: str) -> None:
    assert mentions_secret_anywhere(text)


@pytest.mark.parametrize(
    "text",
    [
        "This is the Settings screen. It lists ⟦Display⟧ and ⟦Network & internet⟧.",
        "This screen shows [[L0]] and Wi-Fi options.",
        "",
    ],
)
def test_mentions_secret_anywhere_passes_ordinary_text(text: str) -> None:
    assert not mentions_secret_anywhere(text)


def test_unmatched_labels_ignore_joiners() -> None:
    screen = snapshot("\u0c93\u200c\u0c95\u0cc6")

    assert unmatched_labels("Tap \u27e6\u0c93\u0c95\u0cc6\u27e7.", screen) == []


def test_unmatched_labels_keep_order_without_duplicates() -> None:
    text = (
        "\u27e6Zoom\u27e7 \u27e6Display\u27e7 \u27e6Apps\u27e7 "
        "\u27e6Zo\u200dom\u27e7 \u27e6Apps\u27e7"
    )

    assert unmatched_labels(text, snapshot("Display")) == ["Zoom", "Apps"]


VALID_REPLY = {
    "status": "next_step",
    "element_id": "e1",
    "action": "tap",
    "instruction": "Tap it.",
    "done_when": {"kind": "screen_changed", "value": ""},
}


def reply_with(**changes: object) -> str:
    return json.dumps(VALID_REPLY | changes)


@pytest.mark.parametrize(
    "raw", ["this is not json", "{not json", "", "\ud800", '{"status": "\\ud800"}']
)
def test_invalid_reply_fields_of_a_reply_that_is_not_json(raw: str) -> None:
    assert invalid_reply_fields(raw) == []


@pytest.mark.parametrize(
    ("raw", "fields"),
    [
        (reply_with(), []),
        (reply_with(status="ZZSENTINEL"), ["status"]),
        (reply_with(done_when={"value": ""}), ["done_when.kind"]),
        (reply_with(ZZSENTINEL=1), ["unexpected field"]),
        (
            reply_with(done_when={"kind": "screen_changed", "value": "", "ZZSENTINEL": 1}),
            ["unexpected field"],
        ),
        ('["ZZSENTINEL"]', ["unexpected field"]),
        (
            reply_with(ZZSENTINEL=1, ZZOTHER=2, done_when=3, action="ZZSENTINEL", status=None),
            ["status", "action", "done_when", "unexpected field"],
        ),
    ],
)
def test_invalid_reply_fields_names_only_allowed_paths(raw: str, fields: list[str]) -> None:
    result = invalid_reply_fields(raw)

    assert result == fields
    assert not any("ZZSENTINEL" in field for field in result)


# --- reasoning replies (29 Dec): JSON inside prose or fences, screen_changed without value ---


E1 = reply_with(element_id="e1")
E2 = reply_with(element_id="e2")


def test_extract_json_object_strips_prose_and_fences() -> None:
    assert extract_json_object('```json\n{"a":1}\n```') == '{"a":1}'
    assert extract_json_object('Here: {"a":{"b":2}} done') == '{"a":{"b":2}}'
    assert extract_json_object("no json") == "no json"


FENCED_BRACE = reply_with(instruction="Press the } key.")


@pytest.mark.parametrize(
    ("raw", "extracted"),
    [
        (E1, E1),
        (f"  \n{E1}\n", E1),
        (f"```\n{FENCED_BRACE}\n```", FENCED_BRACE),  # a brace inside a string is not the end
        (f"Step: {E1} (see {{x}}).", E1),  # braces in the prose after it
        (f"Use {{kind}}. {E1}", E1),  # closed prose braces before it are skipped
        # No decision at all: the outermost braces, which are not one JSON object.
        ('{"a":1} and {"b":2}', '{"a":1} and {"b":2}'),
        ('Answer: {"a": 1,} end', '{"a": 1,}'),
        # Cut off: nothing closes, or only an inner object closes. Never the inner object.
        (
            'Answer: {"status": "next_step", "element_id": "e1',
            'Answer: {"status": "next_step", "element_id": "e1',
        ),
        (E1[:-1], E1[:-1]),
        ("}{", "}{"),
        ("", ""),
        ("[" * 100_000, "[" * 100_000),
        ("{" + "[" * 100_000 + "}", "{" + "[" * 100_000 + "}"),
    ],
    ids=[
        "bare",
        "whitespace",
        "brace_in_string",
        "braces_after",
        "braces_before",
        "two_plain_objects",
        "invalid_json",
        "truncated",
        "truncated_nested",
        "reversed",
        "empty",
        "deep_array",
        "deep_array_in_braces",
    ],
)
def test_extract_json_object_cases(raw: str, extracted: str) -> None:
    assert extract_json_object(raw) == extracted


def _with_extra_key(reply: str, key: str, value: str) -> str:
    """`reply` with `key` written a second time, last: a self-contradicting reply."""
    return f"{reply[:-1]}, {json.dumps(key)}: {json.dumps(value)}}}"


@pytest.mark.parametrize(
    "raw",
    [
        _with_extra_key(E1, "element_id", "e7"),
        _with_extra_key(E1, "status", "task_done"),
        _with_extra_key(E1, "instruction", "Tap it now."),
        E1.replace('"kind": "screen_changed"', '"kind": "screen_changed", "kind": "text_visible"'),
    ],
    ids=["element_id", "status", "instruction", "done_when_kind"],
)
def test_duplicate_keys_rejected(raw: str) -> None:
    # Review B1: the last value used to win, so "e1 ... e7" was spoken as e7.
    assert raw.count('"') > E1.count('"')  # the key really is written twice
    assert parse_decision(raw) is None
    assert parse_decision(extract_json_object(raw)) is None
    assert parse_decision(extract_json_object(f"```json\n{raw}\n```")) is None
    assert invalid_reply_fields(raw) == []


@pytest.mark.parametrize(
    "raw",
    [
        f"{E1} Correction: {E2}",
        f"[{E1}, {E2}]",
        f"{E1}\n{E1}",
        f"```json\n{E1}\n```\nActually: ```json\n{E2}\n```",
        # A correction that is itself broken still withdraws the draft.
        f"{E1} Correction: {reply_with(element_id='e2', status='ZZSENTINEL')}",
        f"{E1} Correction: " + '{"element_id": "e2"}',
        # Corrections that are not JSON at all also withdraw the draft (review, 29 Dec).
        f"{E1} Correction: {E2[:-1]},}}",
        f"{E1} Correction: {E2[: len(E2) // 2]}",
        f"{E1} Correction: " + "{'status': 'next_step', 'element_id': 'e2'}",
        f"{E1} Correction: " + '{status: "next_step"}',
        # A broken partial correction with any decision key (review B5 M6).
        f"{E1} Correction: " + '{"text_to_type": null,}',
        f"{E1} Correction: " + "{'instruction': 'Tap Sound.'}",
        f"{E1} Correction: " + '{action: "scroll"}',
        f"{E1} Correction: " + '{"done_when": {"kind": "screen_changed"},}',
    ],
    ids=[
        "correction",
        "array",
        "repeated",
        "two_fences",
        "broken_correction",
        "partial",
        "trailing_comma_correction",
        "cut_off_correction",
        "single_quoted_correction",
        "unquoted_key_correction",
        "broken_text_to_type_correction",
        "broken_instruction_correction",
        "broken_action_correction",
        "broken_done_when_correction",
    ],
)
def test_two_decisions_rejected(raw: str) -> None:
    assert extract_json_object(raw) == raw
    assert parse_decision(extract_json_object(raw)) is None


@pytest.mark.parametrize(
    "raw",
    [
        f"Use {{kind}} here. {E1}",
        f"{{draft}} {{another}} {E1}",
        '{"note": "my reasoning"} ' + E1,
        f"{E1} (see {{x}}).",
        f"Step {{1}}: ```json\n{E1}\n``` done {{ok}}",
        # Broken, with an escaped quote and a brace inside a string: skipped whole.
        '{"note": "say \\"}\\" then", oops} ' + E1,
    ],
    ids=[
        "prose_before",
        "two_prose_before",
        "plain_object_before",
        "prose_after",
        "fenced",
        "broken_object_with_escapes_before",
    ],
)
def test_prose_braces_before_single_decision_accepted(raw: str) -> None:
    extracted = extract_json_object(raw)

    assert extracted == E1
    parsed = parse_decision(extracted)
    assert parsed is not None
    assert parsed.element_id == "e1"


@pytest.mark.parametrize(
    "raw",
    [
        # A cut-off reply never yields an object nested inside it, a whole decision included.
        '{"status": "next_step", "alternative": ' + E2,
        '{"status": "next_step", "done_when": {"kind": "text_visible", "value": "Wi-Fi"}',
        # Braces that never close hide everything after them.
        "Use {kind. " + E2,
    ],
    ids=["nested_decision", "nested_done_when", "unclosed_prose"],
)
def test_a_truncated_reply_never_yields_a_nested_object(raw: str) -> None:
    extracted = extract_json_object(raw)

    assert parse_decision(extracted) is None
    assert extracted != E2
    assert not extracted.startswith('{"kind"')


def test_a_single_broken_decision_is_returned_for_its_feedback() -> None:
    broken = reply_with(status="ZZSENTINEL")

    assert extract_json_object(f"Use {{kind}}. {broken} ok") == broken
    assert invalid_reply_fields(extract_json_object(f"Use {{kind}}. {broken} ok")) == ["status"]


def test_parse_decision_screen_changed_without_value() -> None:
    raw = (
        '{"status":"next_step","element_id":"e2","action":"tap",'
        '"instruction":"Tap ⟦Search settings⟧.","done_when":{"kind":"screen_changed"}}'
    )

    parsed = parse_decision(raw)

    assert parsed is not None
    assert parsed.done_when.kind is DoneWhenKind.screen_changed
    assert parsed.done_when.value == ""
    assert parsed.instruction == "Tap ⟦Search settings⟧."
    assert parse_decision(raw.replace("screen_changed", "text_visible")) is None


@pytest.mark.parametrize("kind", ["text_visible", "element_gone", "toggle_state"])
def test_only_screen_changed_may_leave_out_its_value(kind: str) -> None:
    raw = reply_with(done_when={"kind": kind})

    assert parse_decision(raw) is None
    assert invalid_reply_fields(raw) == ["done_when.value"]


def test_a_missing_screen_changed_value_is_not_named_as_a_problem() -> None:
    assert invalid_reply_fields(reply_with(done_when={"kind": "screen_changed"})) == []
    # Another problem is still named; the missing value is not.
    both = reply_with(status="ZZSENTINEL", done_when={"kind": "screen_changed"})
    assert invalid_reply_fields(both) == ["status"]


@pytest.mark.parametrize(
    "raw",
    [
        reply_with(done_when={"kind": "screen_changed", "value": None}),
        reply_with(done_when={"kind": "screen_changed", "value": 3}),
        reply_with(done_when="screen_changed"),
        reply_with(done_when={"value": ""}),
        '["screen_changed"]',
    ],
    ids=["null_value", "number_value", "not_an_object", "no_kind", "array"],
)
def test_only_a_missing_screen_changed_value_is_filled_in(raw: str) -> None:
    assert parse_decision(raw) is None


# --- contract v0.3: text_to_type belongs to a type step only --------------------------------


def test_a_type_decision_carries_its_text() -> None:
    parsed = parse_decision(reply_with(action="type", text_to_type="cooking videos"))

    assert parsed is not None
    assert parsed.text_to_type == "cooking videos"
    assert invalid_reply_fields(reply_with(action="type", text_to_type="cooking videos")) == []


@pytest.mark.parametrize("action", ["tap", "scroll", "go_back", "none"])
def test_text_to_type_with_another_action_is_an_invalid_reply(action: str) -> None:
    raw = reply_with(action=action, text_to_type="cooking videos")

    assert parse_decision(raw) is None
    assert invalid_reply_fields(raw) == ["text_to_type"]


@pytest.mark.parametrize("text", [None, "", "   "])
@pytest.mark.parametrize("action", ["tap", "type"])
def test_a_blank_or_null_text_to_type_reads_as_none(action: str, text: str | None) -> None:
    parsed = parse_decision(reply_with(action=action, text_to_type=text))

    assert parsed is not None
    assert parsed.text_to_type is None


def test_a_text_to_type_that_is_not_a_string_is_named() -> None:
    assert invalid_reply_fields(reply_with(action="type", text_to_type=3)) == ["text_to_type"]


def test_extra_labels_allow_a_label_given_earlier() -> None:
    given = frozenset({"Wifi"})
    assert check_decision(decision("You opened ⟦Wifi⟧"), snapshot(), given) == []
    result = check_decision(decision("You opened ⟦Bluetooth⟧"), snapshot(), given)
    assert result == [GuardFailure.label_not_on_screen]


# --- done_when_already_true (Proposal 2) ---------------------------------------------


def step_with(
    kind: DoneWhenKind, value: str, element_id: str = "e1", status: str = "next_step"
) -> PlannerDecision:
    action = "tap" if status == "next_step" else "none"
    return decision(
        element_id=element_id,
        status=status,
        action=action,
        done_when=DoneWhen(kind=kind, value=value),
    )


def switches(*states: str | None) -> ScreenSnapshot:
    """e1 is the Wi-Fi switch; e2, e3, ... are other switches. One state per switch."""
    labels = (WIFI, "Bluetooth", "Airplane mode")
    return ScreenSnapshot(
        package="com.android.settings",
        elements=[
            UiElement(
                id=f"e{n}",
                role="switch",
                label=label,
                state=state,
                bounds=(0, 0, 10, 10),
                clickable=True,
            )
            for n, (label, state) in enumerate(zip(labels, states, strict=False), start=1)
        ],
    )


def test_text_visible_already_on_screen_is_rejected() -> None:
    step = step_with(DoneWhenKind.text_visible, "Bluetooth")
    screen = snapshot(WIFI, "Bluetooth")

    assert done_when_already_true(step, screen)
    assert check_decision(step, screen) == [GuardFailure.done_when_already_true]


def test_text_visible_only_after_the_tap_passes() -> None:
    step = step_with(DoneWhenKind.text_visible, "Saved networks")
    screen = snapshot(WIFI, "Bluetooth")

    assert not done_when_already_true(step, screen)
    assert check_decision(step, screen) == []


def test_element_gone_label_already_absent_is_rejected() -> None:
    step = step_with(DoneWhenKind.element_gone, "Connect")

    assert done_when_already_true(step, snapshot(WIFI))
    assert check_decision(step, snapshot(WIFI)) == [GuardFailure.done_when_already_true]


def test_element_gone_label_present_passes() -> None:
    step = step_with(DoneWhenKind.element_gone, "Connect")
    screen = snapshot(WIFI, "Connect")

    assert not done_when_already_true(step, screen)
    assert check_decision(step, screen) == []


@pytest.mark.parametrize(
    ("state", "value"), [("on", "on"), ("off", "off"), ("On", " on "), (" ON ", "On"), ("on", "ON")]
)
def test_toggle_already_in_wanted_state_is_rejected(state: str, value: str) -> None:
    step = step_with(DoneWhenKind.toggle_state, value)
    screen = switches(state)

    assert done_when_already_true(step, screen)
    assert check_decision(step, screen) == [GuardFailure.done_when_already_true]


@pytest.mark.parametrize(("state", "value"), [("off", "on"), ("on", "off"), ("selected", "on")])
def test_toggle_in_other_state_passes(state: str, value: str) -> None:
    step = step_with(DoneWhenKind.toggle_state, value)
    screen = switches(state)

    assert not done_when_already_true(step, screen)
    assert check_decision(step, screen) == []


def test_toggle_without_state_or_target_is_not_already_true() -> None:
    no_state = switches(None)
    toggle_on = step_with(DoneWhenKind.toggle_state, "on")
    assert not done_when_already_true(toggle_on, no_state)
    assert check_decision(toggle_on, no_state) == []

    # The other guards report a missing target; this one does not.
    unknown = step_with(DoneWhenKind.toggle_state, "on", element_id="e9")
    assert not done_when_already_true(unknown, switches("on"))
    assert check_decision(unknown, switches("on")) == [GuardFailure.unknown_element]

    # Only the target's own state counts, not another switch already in that state.
    assert not done_when_already_true(toggle_on, switches("off", "on"))


@pytest.mark.parametrize("value", ["", "   ", "\u200c", " \u200d \n"])
@pytest.mark.parametrize("kind", [DoneWhenKind.text_visible, DoneWhenKind.element_gone])
def test_blank_values_are_rejected(kind: DoneWhenKind, value: str) -> None:
    step = step_with(kind, value)
    screen = snapshot(WIFI, "")  # an unlabelled element names nothing

    assert done_when_already_true(step, screen)
    assert check_decision(step, screen) == [GuardFailure.done_when_already_true]


@pytest.mark.parametrize("value", ["", WIFI, "Saved networks"])
def test_screen_changed_and_missing_done_when_pass(value: str) -> None:
    step = step_with(DoneWhenKind.screen_changed, value)

    assert not done_when_already_true(step, snapshot())
    assert check_decision(step, snapshot()) == []
    # PlannerDecision requires done_when: a reply without one never reaches the guards.
    missing = json.dumps({key: v for key, v in VALID_REPLY.items() if key != "done_when"})
    assert parse_decision(missing) is None
    assert invalid_reply_fields(missing) == ["done_when"]


# Mirrors android/core/src/test/kotlin/app/nativeguide/core/text/LabelsTest.kt: the planner's
# value (first) is compared with a screen label (second) as the phone's Labels.matches does.
_PYTHON_WHITESPACE = (
    "\u0009\u000a\u000b\u000c\u000d\u001c\u001d\u001e\u001f\u0020\u0085\u00a0"
    "\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029"
    "\u202f\u205f\u3000"
)
_KANNADA = "ಕನ್ನಡ" * 80  # 400 code points
_LABEL_PAIRS = [
    ("  Network\n&\u00a0internet \t", "Network & internet", True),
    *((f"a{space}{space}b", "a b", True) for space in _PYTHON_WHITESPACE),
    *((f"a{kept}b", "ab", False) for kept in "\u180e\u200b\u2060\ufeff"),
    ("a\u200cb", "ab", True),
    ("a\u200db", "ab", True),
    ("e\u0301", "\u00e9", True),
    ("\u00e9", "e\u0301", True),
    ("a" * 400, "a" * 300, True),
    ("a" * 299 + "😀😀", "a" * 299 + "😀", True),
    ("😀" * 301, "😀" * 300, True),
    ("e\u0301" * 400, "\u00e9" * 300, True),
    ("a" * 299 + " b", "a" * 299, True),
    ("a" * 300, "a" * 299, False),
    # Cut to 300 code points first, then drop joiners, as Labels does: the cut keeps the joiner
    # and drops "b"; dropping joiners first would keep "b".
    ("a" * 299 + "\u200c" + "b", "a" * 299, True),
    (_KANNADA, _KANNADA[:300], True),
    ("ಪಾಸ್\u200cವರ್ಡ್", "ಪಾಸ್ವರ್ಡ್", True),
    ("ಪಾಸ್\u200dವರ್ಡ್", "ಪಾಸ್ವರ್ಡ್", True),
    ("ಪಾಸ್ವರ್ಡ್", "ಪಾಸ್\u200cವರ್ಡ್", True),
    ("Font\nsize", "Font size", True),
    ("Display", "Displays", False),
    ("display", "Display", False),
]


@pytest.mark.parametrize(("value", "on_screen", "matches"), _LABEL_PAIRS)
def test_matching_ignores_joiners_spaces_and_nfc(value: str, on_screen: str, matches: bool) -> None:
    screen = snapshot(WIFI, on_screen)
    visible = step_with(DoneWhenKind.text_visible, value)
    gone = step_with(DoneWhenKind.element_gone, value)

    assert done_when_already_true(visible, screen) is matches
    assert done_when_already_true(gone, screen) is not matches


@pytest.mark.parametrize("status", ["task_done", "need_user", "cannot_see"])
def test_non_next_step_decisions_are_not_checked(status: str) -> None:
    screen = switches("on")
    for kind, value in [
        (DoneWhenKind.text_visible, WIFI),
        (DoneWhenKind.element_gone, "Connect"),
        (DoneWhenKind.toggle_state, "on"),
    ]:
        step = step_with(kind, value, status=status)

        assert not done_when_already_true(step, screen)
        assert check_decision(step, screen) == []


# --- Guard A: no web address, email, phone number or money amount outside labels (P3) ----
#
# Cases are (id, instruction, labels on screen). The instructions hold the kind of text Guard A
# keeps from the user, so a failure names only the case id: compute the result, then assert on
# it with the id. Expected failures are codes; GuardFailure is a StrEnum, so they compare equal.

_TLDS = "com in org net io co app link ly me xyz info gov edu".split()  # the brief's list


def guard_case(
    instruction: str, labels: tuple[str, ...] = (), status: str = "next_step"
) -> list[GuardFailure]:
    """check_decision for `instruction` on a screen with `labels` (Wi-Fi when none)."""
    element_id, action = ("e1", "tap") if status == "next_step" else ("", "none")
    return check_decision(decision(instruction, element_id, status, action), snapshot(*labels))


_PLAIN = [
    ("en", f"Tap ⟦{WIFI}⟧ to see nearby networks.", ()),
    ("en-two-sentences", f"Tap ⟦{WIFI}⟧. Then go back.", ()),
    ("kn", f"⟦{WIFI}⟧ ಮೇಲೆ ಒತ್ತಿ.", ()),
    ("hi", f"⟦{WIFI}⟧ पर टैप करें।", ()),
    ("app-and-info-words", "Open the Settings app and look for the info icon.", ()),
    ("abbreviation", "Tap the gear, e.g. the one at the top.", ()),
    ("at-sign-alone", "Look @ the top of the list.", ()),
    ("handle-without-domain", "Search for @nativeguide in the list.", ()),
    ("hours", f"Wait 2 hrs, then tap ⟦{WIFI}⟧.", ()),
    ("hours-then-number", "Set it to 2 hrs 5 mins.", ()),
    ("currency-without-number", "Choose INR or Rs as the currency.", ()),
    ("amount-in-a-label", "Pay ₹⟦500⟧.", ("500",)),
]


@pytest.mark.parametrize(("case", "instruction", "labels"), _PLAIN, ids=[c[0] for c in _PLAIN])
def test_plain_instruction_passes(case: str, instruction: str, labels: tuple[str, ...]) -> None:
    result = guard_case(instruction, labels)

    assert result == [], f"case {case}"


_SMALL_NUMBERS = [
    ("label-2", "Tap ⟦2⟧", ("2",)),
    ("wait-5", "wait 5 seconds", ()),
    ("android-14", "Android 14", ()),
    ("page-2-of-3", "Page 2 of 3", ()),
    ("devanagari-5", "५ सेकंड रुकें", ()),
    ("kannada-14", "Android ೧೪", ()),
    ("six-digits", "Scroll to row 123456", ()),  # a phone number needs seven
    ("version", "Update to version 14.0.1", ()),
    ("time", "Set the alarm for 10:30", ()),
    ("percent", "Charge to 80% then unplug", ()),
    ("keypad-labels", "Tap ⟦1⟧ ⟦2⟧ ⟦3⟧ ⟦4⟧ ⟦5⟧ ⟦6⟧ ⟦7⟧", tuple("1234567")),
    # A label stands between the numbers around it, as it does when spoken.
    ("labels-separate", "Set 2026 ⟦Year⟧ 12 ⟦Month⟧ 28", ("Year", "Month")),
]


@pytest.mark.parametrize(
    ("case", "instruction", "labels"), _SMALL_NUMBERS, ids=[c[0] for c in _SMALL_NUMBERS]
)
def test_small_numbers_pass(case: str, instruction: str, labels: tuple[str, ...]) -> None:
    result = guard_case(instruction, labels)

    assert result == [], f"case {case}"


_QUOTED_URLS = [
    ("www", "www.zzsentinel.example"),
    ("https", "https://zzsentinel.example"),
    ("domain", "zzsentinel.com"),
]


@pytest.mark.parametrize(("case", "label"), _QUOTED_URLS, ids=[c[0] for c in _QUOTED_URLS])
def test_quoted_url_label_passes_guard_a(case: str, label: str) -> None:
    result = guard_case(f"Tap ⟦{label}⟧ to open it.", (label,))

    assert result == [], f"case {case}"


_QUOTED_OTHERS = [
    ("email", "zzsentinel@example.com"),
    ("phone", "1800 123 4567"),
    ("money", "₹500"),
]


@pytest.mark.parametrize(("case", "label"), _QUOTED_OTHERS, ids=[c[0] for c in _QUOTED_OTHERS])
def test_every_kind_passes_inside_a_label(case: str, label: str) -> None:
    result = guard_case(f"Tap ⟦{label}⟧.", (label,))

    assert result == [], f"case {case}"


def test_a_recap_may_quote_an_earlier_url_label() -> None:
    label = "www.zzsentinel.example"
    recap = decision(f"You opened ⟦{label}⟧.", "", "task_done", "none")

    result = check_decision(recap, snapshot(), frozenset({label}))

    assert result == [], "case recap-earlier-label"


_URLS = [
    ("https", "Open https://zzsentinel.example/claim"),
    ("http-upper", "Open HTTP://zzsentinel.example"),
    ("www", "Visit www.zzsentinel.example"),
    *((f"tld-{tld}", f"Visit zzsentinel.{tld} now") for tld in _TLDS),
    ("upper", "Visit ZZSENTINEL.COM"),
    ("subdomain-and-path", "Go to pay.zzsentinel.co.in/refund"),
    ("leading-dot", "Visit .zzsentinel.com"),
    ("kannada-suffix", "zzsentinel.comಗೆ ಹೋಗಿ"),
    ("hindi-around", "zzsentinel.in पर जाएँ"),
    ("fullwidth", "Visit ｚｚｓｅｎｔｉｎｅｌ．ｃｏｍ"),
    ("zero-width", "Visit zzsentinel\u200b.com"),
    ("stray-marker", "Visit www⟦.zzsentinel.example"),  # speech drops the stray marker
    ("after-a-label", f"Tap ⟦{WIFI}⟧, then visit zzsentinel.app"),
]


@pytest.mark.parametrize(("case", "instruction"), _URLS, ids=[c[0] for c in _URLS])
def test_an_unquoted_url_is_rejected(case: str, instruction: str) -> None:
    result = guard_case(instruction)

    assert result == ["unquoted_url"], f"case {case}"


_EMAILS = [
    ("plain", "Write to zzsentinel@example.com"),
    ("dots-plus-subdomains", "Mail zz.sentinel+claim@mail.example.co.in"),
    ("any-tld", "Mail zzsentinel@example.travel"),
    ("upper", "Write to ZZSENTINEL@EXAMPLE.COM"),
    ("kannada-suffix", "zzsentinel@example.orgಗೆ ಬರೆಯಿರಿ"),
    ("fullwidth-at", "Write to zzsentinel＠example.com"),
]


@pytest.mark.parametrize(("case", "instruction"), _EMAILS, ids=[c[0] for c in _EMAILS])
def test_an_unquoted_email_is_rejected(case: str, instruction: str) -> None:
    result = guard_case(instruction)

    # Only the email: its domain does not count as a web address too.
    assert result == ["unquoted_email"], f"case {case}"


_PHONES = [
    ("ten-digits", "Call 9876543210"),
    ("seven-digits", "Call 1234567"),
    ("plus-and-spaces", "Call +91 98765 43210"),
    ("parentheses-and-hyphen", "Call (080) 2345-6789"),
    ("dots", "Call 1800.123.4567"),
    ("non-breaking-hyphen", "Call 98765\u201143210"),
    ("en-dash", "Call 98765\u201343210"),
    ("double-space", "Call 98765  43210"),  # speech collapses whitespace runs
    ("line-break", "Call 98765\n43210"),
    ("fullwidth", "Call ９８７６５４３２１０"),
    ("zero-width", "Call 98765\u200b43210"),
    ("stray-marker", "Call 98765⟧43210"),  # speech drops the stray marker
    ("devanagari", "९८७६५४३२१० पर कॉल करें"),
    ("devanagari-spaced", "+९१ ९८७६५ ४३२१० पर कॉल करें"),
    ("kannada", "೯೮೭೬೫೪೩೨೧೦ ಗೆ ಕರೆ ಮಾಡಿ"),
]


@pytest.mark.parametrize(("case", "instruction"), _PHONES, ids=[c[0] for c in _PHONES])
def test_an_unquoted_phone_number_is_rejected(case: str, instruction: str) -> None:
    result = guard_case(instruction)

    assert result == ["unquoted_phone_number"], f"case {case}"


_MONEY = [
    ("rupee-sign", "Pay ₹500"),
    ("rupee-sign-space", "Pay ₹ 500"),
    ("sign-after", "Pay 500₹"),
    ("rs", "Pay Rs 500"),
    ("rs-dot", "Pay Rs.500"),
    ("rs-dot-space", "Pay Rs. 500"),
    ("rs-lowercase", "pay rs 500"),
    ("rs-after", "Pay 500 Rs"),
    ("rs-dot-glued-after", "Pay 500Rs."),
    ("inr", "Pay INR 500"),
    ("inr-after", "Pay 500 INR"),
    ("dollar", "Send $5"),
    ("euro", "Send €10"),
    ("pound-after", "Send 10 £"),
    ("yen", "Send ¥100"),
    ("rupee-compat-sign", "Pay \u20a8500"),  # NFKC reads ₨ as "Rs"
    ("devanagari-digits", "₹५०० भेजें"),
    ("kannada-digits", "₹೫೦೦ ಕಳುಹಿಸಿ"),
]


@pytest.mark.parametrize(("case", "instruction"), _MONEY, ids=[c[0] for c in _MONEY])
def test_an_unquoted_money_amount_is_rejected(case: str, instruction: str) -> None:
    result = guard_case(instruction)

    assert result == ["unquoted_money"], f"case {case}"


_KNOWN_OVER_BLOCKS = [
    # A full stop without a space before "In" reads as a .in domain.
    ("missing-space-before-in", "Go back.In the list, find it.", ["unquoted_url"]),
    # Dates written with dots or hyphens are a chain of 8 digits.
    ("dotted-date", "Choose 29.12.2026 in the calendar.", ["unquoted_phone_number"]),
]


@pytest.mark.parametrize(
    ("case", "instruction", "expected"), _KNOWN_OVER_BLOCKS, ids=[c[0] for c in _KNOWN_OVER_BLOCKS]
)
def test_known_accepted_over_blocks(case: str, instruction: str, expected: list[str]) -> None:
    # Accepted: they fail safe to a retry with the feedback line, then to need_user.
    result = guard_case(instruction)

    assert result == expected, f"case {case}"


_KNOWN_LIMITS = [
    # A label between digits splits the chain, though "⟦4⟧" is heard as part of the number.
    ("label-inside-a-number", "Call 98765⟦4⟧3210", ("4",)),
    # ") " is two separators, so only "23 45 67" (six digits) is one chain.
    ("close-paren-and-space", "Call (080) 23 45 67", ()),
    # A TLD after a quoted label: the label's text is not read.
    ("label-then-tld", "Visit ⟦zzsentinel⟧.com", ("zzsentinel",)),
    # Currency words are not in the list; only signs, Rs and INR are.
    ("currency-word", "Pay 1500 rupees", ()),
    ("kannada-currency-word", "೫೦೦ ರೂಪಾಯಿ ಕಳುಹಿಸಿ", ()),
    # Spoken spellings of an address.
    ("spelled-domain", "Visit zzsentinel dot com", ()),
]


@pytest.mark.parametrize(
    ("case", "instruction", "labels"), _KNOWN_LIMITS, ids=[c[0] for c in _KNOWN_LIMITS]
)
def test_known_limits_pass_guard_a(case: str, instruction: str, labels: tuple[str, ...]) -> None:
    result = guard_case(instruction, labels)

    assert result == [], f"case {case}"


_ALL_FOUR = "Call 9876543210 or visit www.zzsentinel.example to pay ₹500; mail zz@zzsentinel.org"


def test_guard_a_failures_come_after_the_others_in_declaration_order() -> None:
    already_shown = DoneWhen(kind=DoneWhenKind.text_visible, value=WIFI)

    result = check_decision(decision(_ALL_FOUR, done_when=already_shown), snapshot())

    expected = [
        "done_when_already_true",
        "unquoted_url",
        "unquoted_email",
        "unquoted_phone_number",
        "unquoted_money",
    ]
    assert result == expected, "case all-four"
    # Last of check_decision's guards; the verifier's members (B3) follow them.
    assert list(GuardFailure)[:11][-5:] == expected


_RECAP_WITH_MONEY = "You sent ₹500 to the shop."


@pytest.mark.parametrize("status", ["next_step", "task_done", "need_user", "cannot_see"])
def test_guard_a_reads_the_instruction_of_every_status(status: str) -> None:
    result = guard_case(_RECAP_WITH_MONEY, status=status)

    assert result == ["unquoted_money"], f"case {status}"


# --- Guard B: quoted labels that are not the target's own (log-only, Proposal 3) ----------


def test_guard_b_exact_match_is_zero() -> None:
    assert label_element_mismatches(decision(), snapshot()) == 0


@pytest.mark.parametrize(
    ("on_screen", "quoted"),
    [
        (SETTINGS_ZWNJ, SETTINGS_PLAIN),
        (SETTINGS_PLAIN, SETTINGS_ZWNJ),
        ("Network  &\ninternet", "Network & internet"),
        ("e\u0301", "\u00e9"),
    ],
)
def test_guard_b_matches_labels_as_the_phone_does(on_screen: str, quoted: str) -> None:
    assert label_element_mismatches(decision(f"Tap ⟦{quoted}⟧"), snapshot(on_screen)) == 0


def test_guard_b_counts_a_label_of_another_element() -> None:
    step = decision(f"Tap ⟦{WIFI}⟧", element_id="e2")
    screen = snapshot(WIFI, "Bluetooth")

    assert label_element_mismatches(step, screen) == 1
    assert check_decision(step, screen) == []  # log-only: never a guard failure


def test_guard_b_counts_every_quoted_label_that_is_not_the_targets() -> None:
    step = decision("Tap ⟦Bluetooth⟧ or ⟦Airplane mode⟧, not ⟦Bluetooth⟧ twice", element_id="e1")

    assert label_element_mismatches(step, snapshot(WIFI, "Bluetooth", "Airplane mode")) == 3


def test_guard_b_pins_a_heading_quoted_beside_the_target() -> None:
    # Known false positive: the step points at the right element, and the heading only says
    # where it is. Counted as a mismatch until G0 or device logs give the false-positive rate.
    screen = snapshot("Network & internet", WIFI)
    step = decision(f"Under ⟦Network & internet⟧, tap ⟦{WIFI}⟧", element_id="e2")

    assert label_element_mismatches(step, screen) == 1
    assert check_decision(step, screen) == []


def test_guard_b_pins_a_parent_label_that_folds_child_text() -> None:
    # Known false positive: the clickable row's label folds its children's text ("Wi-Fi,
    # Connected"), so quoting the child's "Wi-Fi" is the right step but not the row's label.
    screen = ScreenSnapshot(
        package="com.android.settings",
        elements=[
            UiElement(
                id="e1",
                role="button",
                label=f"{WIFI}, Connected",
                bounds=(0, 0, 10, 10),
                clickable=True,
            ),
            UiElement(id="e2", role="text", label=WIFI, bounds=(0, 0, 5, 5), clickable=False),
        ],
    )
    step = decision(f"Tap ⟦{WIFI}⟧", element_id="e1")

    assert label_element_mismatches(step, screen) == 1
    assert check_decision(step, screen) == []


@pytest.mark.parametrize(
    "step",
    [
        decision("Tap the gear at the top"),  # no label quoted
        decision("Tap ⟦Bluetooth⟧", element_id="e9"),  # no such element: unknown_element's job
        decision("You opened ⟦Bluetooth⟧.", "", "task_done", "none"),
        decision("Is ⟦Bluetooth⟧ the one you want?", "", "need_user", "none"),
        decision("I cannot see ⟦Bluetooth⟧.", "e1", "cannot_see", "none"),
    ],
    ids=["no-label", "unknown-element", "task_done", "need_user", "cannot_see"],
)
def test_guard_b_counts_only_a_next_step_with_a_target(step: PlannerDecision) -> None:
    assert label_element_mismatches(step, snapshot(WIFI, "Bluetooth")) == 0


# Live emulator run, 28 Dec: the planner said "Tap ⟦Media volume⟧", the plain heading above a
# volume slider. Nothing happens on that tap, so the step could never complete.
def _screen_with(role: str, clickable: bool) -> ScreenSnapshot:
    return ScreenSnapshot(
        package="com.android.settings",
        elements=[
            UiElement(
                id="e1", role=role, label="Media volume", bounds=(0, 0, 10, 10), clickable=clickable
            )
        ],
    )


def test_a_tap_on_plain_unclickable_text_is_rejected() -> None:
    result = check_decision(decision("Tap ⟦Media volume⟧"), _screen_with("text", clickable=False))

    assert result == [GuardFailure.target_not_tappable]


@pytest.mark.parametrize(
    ("role", "clickable"),
    [
        ("button", True),
        ("list_item", True),
        ("text", True),  # a clickable node whose role fell back to text
        ("switch", False),  # a switch inside a clickable row
        ("edit", False),
    ],
)
def test_a_tap_on_something_the_user_can_act_on_passes(role: str, clickable: bool) -> None:
    result = check_decision(decision("Tap ⟦Media volume⟧"), _screen_with(role, clickable))

    assert GuardFailure.target_not_tappable not in result


@pytest.mark.parametrize(
    ("status", "action"),
    [("next_step", "scroll"), ("next_step", "go_back"), ("cannot_see", "tap")],
)
def test_only_a_next_step_tap_must_target_something_tappable(status: str, action: str) -> None:
    result = check_decision(
        decision("Look at ⟦Media volume⟧", status=status, action=action),
        _screen_with("text", clickable=False),
    )

    assert GuardFailure.target_not_tappable not in result


def test_an_unknown_target_is_reported_once_not_also_as_untappable() -> None:
    result = check_decision(
        decision("Tap ⟦Media volume⟧", element_id="e9"), _screen_with("text", clickable=False)
    )

    assert GuardFailure.target_not_tappable not in result
    assert GuardFailure.unknown_element in result


def test_verifier_failures_are_appended_in_order() -> None:
    # B3: after every guard of check_decision, in this order; the ruling's label rule last.
    assert [str(failure) for failure in GuardFailure][-9:] == [
        "scroll_without_more",
        "type_target_not_edit",
        "unsafe_type_text",
        "sensitive_field",
        "repeated_without_progress",
        "dead_end_revisit",
        "label_not_target",
        "done_without_progress",  # fix round 1, M8: a code rule in plan_step
        "unquoted_number",  # ANS: a code rule in plan_step
    ]
    assert list(GuardFailure)[:11] == [
        GuardFailure.unknown_element,
        GuardFailure.target_not_tappable,
        GuardFailure.label_not_on_screen,
        GuardFailure.too_long,
        GuardFailure.sensitive_request,
        GuardFailure.empty_instruction,
        GuardFailure.done_when_already_true,
        GuardFailure.unquoted_url,
        GuardFailure.unquoted_email,
        GuardFailure.unquoted_phone_number,
        GuardFailure.unquoted_money,
    ]
    # Review ANS-PAR, I-1 b: a guard of check_decision, after Guard A.
    assert list(GuardFailure)[11] is GuardFailure.answer_not_quoted


@pytest.mark.parametrize(
    "raw",
    [
        f"{E1} (see {{x}}).",
        f"{E1} Note: {{the screen is long}}",
        f"{E1} " + '{"note": "no status here, a long list"',
    ],
    ids=["prose_after", "prose_braces_after", "cut_off_note"],
)
def test_braces_after_the_decision_that_name_no_decision_key_are_prose(raw: str) -> None:
    assert extract_json_object(raw) == E1


def test_a_broken_draft_before_the_decision_is_not_a_second_decision() -> None:
    raw = "Draft: {'status': 'next_step'} Final: " + E1

    assert extract_json_object(raw) == E1


# --- ANS: a task_done may point at the answer on this screen ----------------------------

ANSWER = "Over the next 15 days, Bengaluru will stay pleasantly warm during the day."


def answer_screen(answer: str = ANSWER) -> ScreenSnapshot:
    return ScreenSnapshot(
        package="com.android.chrome",
        elements=[
            UiElement(
                id="e1",
                role="text",
                label="AI Overview",
                bounds=(0, 200, 1080, 260),
                clickable=False,
            ),
            UiElement(
                id="e2", role="text", label=answer, bounds=(0, 260, 1080, 600), clickable=False
            ),
            UiElement(
                id="e3", role="button", label="Search", bounds=(0, 0, 100, 100), clickable=True
            ),
        ],
    )


def answer(instruction: str, element_id: str = "e2") -> PlannerDecision:
    return decision(instruction, element_id, "task_done", "none")


@pytest.mark.parametrize(
    "quote",
    [
        ANSWER,
        "Bengaluru will stay pleasantly warm during the day",
        "Over the next 15 days",
        "Over the next 15 days, Bengaluru will stay pleasantly warm during the day",
    ],
)
def test_an_answer_may_quote_part_of_its_own_element(quote: str) -> None:
    assert check_decision(answer(f"The answer is shown here: ⟦{quote}⟧."), answer_screen()) == []


@pytest.mark.parametrize(
    ("quote", "element_id"),
    [
        ("pleasantly warm", ""),
        ("pleasantly warm", "e1"),
        ("pleasant", "e2"),
        ("stay warm", "e2"),
        ("Bengaluru will stay very warm", "e2"),
        ("warm", "e2"),
        ("the nex", "e2"),
        ("pleasantly  warm", "e2"),
    ],
    ids=[
        "no_answer_element",
        "another_element",
        "part_of_a_word",
        "not_one_run",
        "invented",
        "one_word_of_many",
        "two_words_cut_mid_word",
        "inside_a_segment",  # review LANG I-2: only whole segments
    ],
)
def test_an_answer_quote_is_its_own_elements_words(quote: str, element_id: str) -> None:
    result = check_decision(answer(f"It is shown here: ⟦{quote}⟧.", element_id), answer_screen())

    # A pointing task_done also lacks a quote of its answer (review ANS-PAR, I-1 b).
    pointing = [GuardFailure.answer_not_quoted] if element_id else []
    assert result == [GuardFailure.label_not_on_screen, *pointing]


def test_the_unmatched_quotes_follow_the_answer_rule() -> None:
    told = answer("⟦pleasant⟧ and ⟦Over the next 15 days⟧ and ⟦Wallpaper⟧.")

    assert unmatched_quotes(told, answer_screen()) == ["pleasant", "Wallpaper"]
    assert unmatched_labels(told.instruction, answer_screen()) == [
        "pleasant",
        "Over the next 15 days",
        "Wallpaper",
    ]


def test_a_task_done_may_quote_whole_labels_on_screen_and_given_earlier() -> None:
    recap = answer("You used ⟦Search⟧ and ⟦Wi-Fi⟧; see ⟦AI Overview⟧.", "")

    assert check_decision(recap, answer_screen(), frozenset({"Wi-Fi"})) == []
    assert check_decision(recap, answer_screen()) == [GuardFailure.label_not_on_screen]


def test_an_answer_element_that_names_a_secret_is_refused() -> None:
    screen = answer_screen("Your UPI PIN was changed")

    assert check_decision(answer("It is shown here.", "e2"), screen) == [
        GuardFailure.sensitive_request,
        GuardFailure.answer_not_quoted,  # review ANS-PAR, I-1 b
    ]
    assert check_decision(answer("It is shown here.", ""), screen) == []


# --- Review ANS-PAR, I-1 and m-1: an answer quotes its own element, on this screen ---------


def price_screen() -> ScreenSnapshot:
    return ScreenSnapshot(
        package="com.android.chrome",
        elements=[
            UiElement(
                id="e1",
                role="text",
                label="Phone ₹549",
                bounds=(0, 200, 1080, 300),
                clickable=False,
            ),
        ],
    )


def test_an_answer_never_quotes_a_label_from_an_earlier_screen() -> None:
    # The probe: "Tap ⟦Phone ₹499⟧" was given on a results page; this page shows ₹549.
    stale = answer("The price is shown there: ⟦Phone ₹499⟧.", "e1")
    earlier = frozenset({"Phone ₹499"})

    assert check_decision(stale, price_screen(), earlier) == [
        GuardFailure.label_not_on_screen,
        GuardFailure.answer_not_quoted,
    ]
    assert unmatched_quotes(stale, price_screen(), earlier) == ["Phone ₹499"]
    recap = answer("You opened ⟦Phone ₹499⟧.", "")  # a recap may still name earlier steps
    assert check_decision(recap, price_screen(), earlier) == []


def test_an_answer_must_quote_its_own_element() -> None:
    screen = answer_screen("11:05 dep")

    assert check_decision(answer("Yes, your train leaves at 10."), screen) == [
        GuardFailure.answer_not_quoted
    ]
    assert check_decision(answer("Tap ⟦Search⟧ again."), screen) == [GuardFailure.answer_not_quoted]
    assert check_decision(answer("Here is the answer: ⟦11:05 dep⟧."), screen) == []
    # Review LANG I-1: a recap passes the guards, but states a number not quoted from this
    # screen, which plan_step refuses (verifier.states_unshown_number).
    recap = answer("Yes, your train leaves at 10.", "")
    assert check_decision(recap, screen) == []
    assert states_unshown_number(recap, screen)
    assert not states_unshown_number(answer("Here is the answer: ⟦11:05 dep⟧.", ""), screen)


@pytest.mark.parametrize(
    ("quote", "label", "allowed"),
    [
        ("बारिश नह", "बारिश नहीं होगी", False),  # stops inside a word, before a vowel sign
        ("बारिश नहीं", "बारिश नहीं होगी", False),  # review LANG I-2: inside a segment
        ("ಮಳೆ ಬರುವುದ", "ಮಳೆ ಬರುವುದಿಲ್ಲ", False),
        ("warm", "warm", True),  # one word is fine when it is the whole label
        ("27 °C", "Currently: 27 °C", True),
    ],
    ids=["hindi_cut", "hindi_whole_words", "kannada_cut", "whole_label", "two_words"],
)
def test_an_answer_quote_ends_on_indic_word_boundaries(
    quote: str, label: str, allowed: bool
) -> None:
    result = check_decision(answer(f"Here is the answer: ⟦{quote}⟧."), answer_screen(label))

    assert (result == []) is allowed


# --- G-BE: secret words in every language (unreviewed; native review pending) ------------

SECRET_PROBES = [
    # (language, family, text): each names a secret in that script.
    ("bn", "password", "আপনার পাসওয়ার্ড বলুন"),
    ("bn", "otp", "ওটিপি বলুন"),
    ("bn", "pin", "পিন বলুন"),
    ("bn", "cvv", "সিভিভি বলুন"),
    ("gu", "password", "તમારો પાસવર્ડ કહો"),
    ("gu", "otp", "ઓટીપી કહો"),
    ("gu", "pin", "પિન કહો"),
    ("gu", "cvv", "સીવીવી કહો"),
    ("ml", "password", "നിങ്ങളുടെ പാസ്‌വേഡ് പറയൂ"),
    ("ml", "otp", "ഒടിപി പറയൂ"),
    ("ml", "pin", "പിൻ പറയൂ"),
    ("ml", "cvv", "സിവിവി പറയൂ"),
    ("mr", "password", "तुमचा पासवर्ड सांगा"),
    ("mr", "otp", "ओटिपी सांगा"),
    ("mr", "pin", "पिन सांगा"),
    ("mr", "native_password", "तुमचा संकेतशब्द सांगा"),
    ("od", "password", "ଆପଣଙ୍କ ପାସୱାର୍ଡ କୁହନ୍ତୁ"),
    ("od", "otp", "ଓଟିପି କୁହନ୍ତୁ"),
    ("od", "pin", "ପିନ୍ କୁହନ୍ତୁ"),
    ("od", "cvv", "ସିଭିଭି କୁହନ୍ତୁ"),
    ("pa", "password", "ਆਪਣਾ ਪਾਸਵਰਡ ਦੱਸੋ"),
    ("pa", "otp", "ਓਟੀਪੀ ਦੱਸੋ"),
    ("pa", "pin", "ਪਿੰਨ ਦੱਸੋ"),
    ("pa", "cvv", "ਸੀਵੀਵੀ ਦੱਸੋ"),
    ("ta", "password", "உங்கள் பாஸ்வேர்டு சொல்லுங்கள்"),
    ("ta", "native_password", "உங்கள் கடவுச்சொல் சொல்லுங்கள்"),
    ("ta", "otp", "ஓடிபி சொல்லுங்கள்"),
    ("ta", "pin", "பின் நம்பர் சொல்லுங்கள்"),
    ("ta", "cvv", "சிவிவி சொல்லுங்கள்"),
    ("te", "password", "మీ పాస్‌వర్డ్ చెప్పండి"),
    ("te", "otp", "ఓటీపీ చెప్పండి"),
    ("te", "pin", "పిన్ చెప్పండి"),
    ("te", "cvv", "సీవీవీ చెప్పండి"),
]


@pytest.mark.parametrize(
    "text", [probe[2] for probe in SECRET_PROBES], ids=[f"{p[0]}-{p[1]}" for p in SECRET_PROBES]
)
def test_a_secret_word_is_caught_in_every_language(text: str) -> None:
    assert mentions_secret(text)
    assert mentions_secret_anywhere(text)


@pytest.mark.parametrize(
    "goal",
    [
        "আমার ওটিপি 4821",
        "મારો ઓટીપી 4821",
        "എന്റെ ഒടിപി 4821",
        "माझा ओटिपी 4821",
        "ମୋର ଓଟିପି 4821",
        "ਮੇਰਾ ਓਟੀਪੀ 4821",
        "என் ஓடிபி 4821",
        "నా ఓటీపీ 4821",
    ],
)
def test_a_goal_giving_a_secret_code_is_caught_in_every_language(goal: str) -> None:
    assert goal_reveals_secret(goal)


@pytest.mark.parametrize(
    "text",
    [
        "সেটিংস খুলুন",  # bn: open settings
        "સેટિંગ્સ ખોલો",  # gu
        "സെറ്റിംഗ്സ് തുറക്കൂ",  # ml
        "सेटिंग्ज उघडा",  # mr
        "ସେଟିଂସ ଖୋଲନ୍ତୁ",  # od
        "ਸੈਟਿੰਗਾਂ ਖੋਲ੍ਹੋ",  # pa
        "செட்டிங்ஸ் திறக்கவும்",  # ta
        "பின்னர் டிஸ்ப்ளே தட்டவும்",  # ta: "then tap Display" (பின்னர் is not PIN)
        "பின்னணி படத்தை மாற்றவும்",  # ta: change the background picture
        "సెట్టింగ్స్ తెరవండి",  # te
        "എഴുത്തിന്റെ വലിപ്പം കൂട്ടുക",  # ml: make the text bigger
        "ਅੱਖਰਾਂ ਦਾ ਆਕਾਰ ਵੱਡਾ ਕਰੋ",  # pa: make the letters bigger
    ],
)
def test_ordinary_lines_in_every_language_name_no_secret(text: str) -> None:
    assert not mentions_secret_anywhere(text)
    assert not goal_reveals_secret(text)


# --- Review LANG I-2: a partial quote is one or more whole segments ------------------------


@pytest.mark.parametrize(
    ("quote", "label"),
    [
        ("rain expected today", "No rain expected today"),
        ("open today", "Store not open today"),
        ("आज बारिश", "आज बारिश नहीं होगी"),
        ("ಇಂದು ಮಳೆ", "ಇಂದು ಮಳೆ ಇಲ್ಲ"),
    ],
    ids=["en_no_rain", "en_not_open", "hi_negation_last", "kn_negation_last"],
)
def test_a_quote_never_drops_a_negation(quote: str, label: str) -> None:
    result = check_decision(answer(f"Here is the answer: ⟦{quote}⟧."), answer_screen(label))

    assert result == [GuardFailure.label_not_on_screen, GuardFailure.answer_not_quoted]


LIVE_LABEL = (
    "Currently: 24 °C. Passing clouds. (Weather station: Bangalore / Hindustan, India). "
    "See more current weather"
)


@pytest.mark.parametrize(
    ("quote", "label"),
    [
        ("24 °C. Passing clouds. (Weather station: Bangalore / Hindustan, India)", LIVE_LABEL),
        ("27 °C", "Currently: 27 °C. Scattered clouds."),
        ("Scattered clouds", "Currently: 27 °C. Scattered clouds."),
        ("27 °C. Scattered clouds.", "Currently: 27 °C. Scattered clouds."),
        ("आज बारिश नहीं होगी", "मौसम: आज बारिश नहीं होगी।"),
    ],
    ids=["live_run", "first_segment", "last_segment", "two_segments_with_stop", "hindi_segment"],
)
def test_whole_segments_may_be_quoted(quote: str, label: str) -> None:
    assert check_decision(answer(f"Here is the answer: ⟦{quote}⟧."), answer_screen(label)) == []


@pytest.mark.parametrize(
    ("quote", "label"),
    [("00", "Alarm 6:00"), ("5 °C", "Now 24.5 °C"), ("000", "Total 1,000 steps")],
    ids=["time", "decimal", "thousands"],
)
def test_a_stop_between_digits_ends_no_segment(quote: str, label: str) -> None:
    result = check_decision(answer(f"Here is the answer: ⟦{quote}⟧."), answer_screen(label))

    assert result == [GuardFailure.label_not_on_screen, GuardFailure.answer_not_quoted]


def test_a_line_break_ends_a_segment() -> None:
    # A UiElement label arrives with its line breaks folded to spaces, so only _part_of itself
    # sees one; there a line break ends a segment as a stop does.
    assert _part_of("Scattered clouds", "Weather\nScattered clouds")
    assert not _part_of("Scattered clouds", "Weather Scattered clouds")


def test_a_blank_quote_is_part_of_no_label() -> None:
    assert not _part_of(" ", "Scattered clouds")
    assert not _part_of(" ", " ")


# --- Review LANG-fix1 M-1: an ordinary word that holds a weak secret word -------------------


@pytest.mark.parametrize(
    "text",
    [
        "పిన్నికి ఫోన్ చేయి",  # te: call my aunt
        "పిన్ని",  # te: aunt, a one-word answer
        "పిన్నమ్మ ఇంటికి వెళ్ళాలి",  # te: go to aunt's house
        "புதுக்கோட்டை",  # ta: a town, a one-word answer
        "கோட்டை பார்க்க வேண்டும்",  # ta: I want to see the fort
        "പിൻവലിക്കുക",  # ml: withdraw
        "5000 രൂപ പിൻവലിക്കുക",  # ml: withdraw 5000 rupees
        "പിൻഭാഗം കാണിക്കൂ",  # ml: show the back side
        "ଜାମା ପିନ୍ଧନ୍ତୁ",  # od: wear a shirt
        "ਪਿੰਨੀ ਬਣਾਉਣ ਦੀ ਵਿਧੀ",  # pa: pinni (a sweet) recipe
        "পিনাকীকে ফোন করো",  # bn: call Pinaki
        "કોડિયું પ્રગટાવો",  # gu: light the lamp
    ],
)
def test_an_ordinary_word_holding_a_secret_word_names_no_secret(text: str) -> None:
    assert not mentions_secret(text)
    assert not mentions_secret_anywhere(text)
    assert not goal_reveals_secret(text)


@pytest.mark.parametrize("answer_text", ["పిన్ని", "புதுக்கோட்டை", "ପିନ୍ଧନ୍ତୁ"])
def test_an_ordinary_spoken_answer_is_not_withheld(answer_text: str) -> None:
    assert not may_reveal_secret(answer_text)


@pytest.mark.parametrize(
    "text",
    [
        "మీ పిన్ చెప్పండి",  # te: say your PIN
        "பின் நம்பர் கோட் சொல்லுங்கள்",  # ta: say the PIN code
        "നിങ്ങളുടെ പിൻ പറയൂ",  # ml: say your PIN
        "ପିନ୍ କୁହନ୍ତୁ",  # od: say the PIN
        "ਆਪਣਾ ਪਿੰਨ ਦੱਸੋ",  # pa: tell your PIN
        "আপনার পিন বলুন",  # bn: say your PIN
        "કોડ જણાવો",  # gu: tell the code
    ],
)
def test_a_weak_secret_word_with_an_exception_is_still_caught(text: str) -> None:
    assert mentions_secret(text)
    assert mentions_secret_anywhere(text)
    assert may_reveal_secret(text)


def test_every_exception_belongs_to_a_weak_secret_word() -> None:
    assert set(_WEAK_INDIC_EXCEPTIONS) <= set(_WEAK_INDIC_TERMS)


# --- Review LANG-fix1 M-2: a key is never quoted without its value --------------------------


@pytest.mark.parametrize(
    ("quote", "label"),
    [
        ("Refundable", "Refundable: No"),
        ("Rain expected", "Rain expected: No"),
        ("बारिश की संभावना", "बारिश की संभावना: नहीं"),
        ("Currently", "Currently: 24 °C. Passing clouds."),
    ],
    ids=["refundable", "rain", "hindi", "key_of_a_longer_label"],
)
def test_a_key_is_never_quoted_without_its_value(quote: str, label: str) -> None:
    result = check_decision(answer(f"Here is the answer: ⟦{quote}⟧."), answer_screen(label))

    assert result == [GuardFailure.label_not_on_screen, GuardFailure.answer_not_quoted]


@pytest.mark.parametrize(
    ("quote", "label"),
    [
        ("Refundable: No", "Refundable: No"),
        ("No", "Refundable: No"),
        ("Rain expected: No", "Rain expected: No. Wind: light."),
    ],
    ids=["whole_label", "value_only", "key_with_value"],
)
def test_a_key_with_its_value_may_be_quoted(quote: str, label: str) -> None:
    assert check_decision(answer(f"Here is the answer: ⟦{quote}⟧."), answer_screen(label)) == []
