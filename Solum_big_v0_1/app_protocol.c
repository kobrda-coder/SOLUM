#include "app_protocol.h"

#include <string.h>

#include "solum_display.h"

#define APP_CAP_PING              (1u << 0)
#define APP_CAP_GET_INFO          (1u << 1)
#define APP_CAP_TEST_MODE         (1u << 2)
#define APP_CAP_TEXT_BUFFER       (1u << 3)
#define APP_CAP_DISPLAY_DRIVER    (1u << 4)
#define APP_CAP_BIG_JD_BWRY       (1u << 5)
#define APP_CAP_BITMAP_TRANSFER   (1u << 6)

static void write_u16_le(uint8_t *dst, uint16_t value)
{
    dst[0] = (uint8_t)(value & 0xffu);
    dst[1] = (uint8_t)((value >> 8) & 0xffu);
}

static void write_u32_le(uint8_t *dst, uint32_t value)
{
    dst[0] = (uint8_t)(value & 0xffu);
    dst[1] = (uint8_t)((value >> 8) & 0xffu);
    dst[2] = (uint8_t)((value >> 16) & 0xffu);
    dst[3] = (uint8_t)((value >> 24) & 0xffu);
}

static uint32_t read_u32_le(const uint8_t *src)
{
    return (uint32_t)src[0] |
           ((uint32_t)src[1] << 8) |
           ((uint32_t)src[2] << 16) |
           ((uint32_t)src[3] << 24);
}

static uint16_t read_u16_le(const uint8_t *src)
{
    return (uint16_t)src[0] | ((uint16_t)src[1] << 8);
}

static size_t app_text_len(const char *text)
{
    size_t len = 0u;
    while ((len < APP_PROTOCOL_MAX_TEXT_LEN) && (text[len] != '\0')) {
        len++;
    }
    return len;
}

static void response_begin(const app_request_t *request, app_status_t status, size_t payload_len, app_response_t *response)
{
    response->buffer[0] = request->cmd_id;
    response->buffer[1] = request->seq;
    response->buffer[2] = (uint8_t)status;
    write_u16_le(&response->buffer[3], (uint16_t)payload_len);
    response->len = 5u + payload_len;
}

static void response_status_only(const app_request_t *request, app_status_t status, app_response_t *response)
{
    response_begin(request, status, 0u, response);
}

void app_state_init(app_state_t *state)
{
    memset(state, 0, sizeof(*state));
    state->test_mode = APP_TEST_MODE_NORMAL;
    state->bitmap_enabled = false;
    state->info.protocol_version = 1u;
    state->info.fw_version_major = 0u;
    state->info.fw_version_minor = 3u;
    state->info.fw_version_patch = 9u;
    state->info.capabilities = APP_CAP_PING | APP_CAP_GET_INFO | APP_CAP_TEST_MODE | APP_CAP_TEXT_BUFFER | APP_CAP_DISPLAY_DRIVER | APP_CAP_BIG_JD_BWRY | APP_CAP_BITMAP_TRANSFER;
    state->info.battery_mv = 0u;
    state->info.display_state = 0u;
}

bool app_parse_request(const uint8_t *data, size_t len, app_request_t *request)
{
    uint16_t payload_len;

    if ((data == NULL) || (request == NULL) || (len < 4u)) {
        return false;
    }

    payload_len = (uint16_t)data[2] | ((uint16_t)data[3] << 8);
    if (((size_t)payload_len != (len - 4u)) || (payload_len > APP_PROTOCOL_MAX_PAYLOAD_LEN)) {
        return false;
    }

    request->cmd_id = data[0];
    request->seq = data[1];
    request->payload_len = payload_len;
    request->payload = &data[4];
    return true;
}

void app_handle_request(app_state_t *state, const app_request_t *request, app_response_t *response)
{
    if ((state == NULL) || (request == NULL) || (response == NULL)) {
        return;
    }

    switch (request->cmd_id) {
    case APP_CMD_PING:
        if (request->payload_len > 16u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        response_begin(request, APP_STATUS_OK, request->payload_len, response);
        if (request->payload_len > 0u) {
            memcpy(&response->buffer[5], request->payload, request->payload_len);
        }
        return;

    case APP_CMD_GET_INFO:
        if (request->payload_len != 0u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        response_begin(request, APP_STATUS_OK, 11u, response);
        response->buffer[5] = state->info.protocol_version;
        response->buffer[6] = state->info.fw_version_major;
        response->buffer[7] = state->info.fw_version_minor;
        response->buffer[8] = state->info.fw_version_patch;
        write_u32_le(&response->buffer[9], state->info.capabilities);
        write_u16_le(&response->buffer[13], state->info.battery_mv);
        response->buffer[15] = state->info.display_state;
        return;

    case APP_CMD_SET_TEST_MODE:
        if (request->payload_len != 1u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        if (request->payload[0] > APP_TEST_MODE_DEMO) {
            response_status_only(request, APP_STATUS_INVALID_STATE, response);
            return;
        }
        state->bitmap_enabled = false;
        state->status_card_enabled = false;
        state->test_mode = (app_test_mode_t)request->payload[0];
        state->info.display_state = (uint8_t)state->test_mode;
        response_status_only(request, APP_STATUS_OK, response);
        return;

    case APP_CMD_SET_TEXT:
        if ((request->payload_len == 0u) || (request->payload_len > APP_PROTOCOL_MAX_TEXT_LEN)) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        memcpy(state->text, request->payload, request->payload_len);
        state->text[request->payload_len] = '\0';
        state->bitmap_enabled = false;
        state->status_card_enabled = false;
        state->test_mode = APP_TEST_MODE_NORMAL;
        state->info.display_state = (uint8_t)state->test_mode;
        response_status_only(request, APP_STATUS_OK, response);
        return;

    case APP_CMD_SET_STATUS_CARD: {
        uint8_t title_len;
        uint8_t value_len;

        if (request->payload_len < 3u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        if (request->payload[0] > APP_RENDER_THEME_CRITICAL) {
            response_status_only(request, APP_STATUS_INVALID_STATE, response);
            return;
        }

        title_len = request->payload[1];
        value_len = request->payload[2];
        if ((title_len == 0u) || (title_len > APP_PROTOCOL_MAX_RENDER_TITLE_LEN) ||
            (value_len == 0u) || (value_len > APP_PROTOCOL_MAX_RENDER_VALUE_LEN) ||
            ((size_t)(3u + title_len + value_len) != request->payload_len)) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }

        state->bitmap_enabled = false;
        state->render_theme = (app_render_theme_t)request->payload[0];
        memcpy(state->render_title, &request->payload[3], title_len);
        state->render_title[title_len] = '\0';
        memcpy(state->render_value, &request->payload[3 + title_len], value_len);
        state->render_value[value_len] = '\0';
        state->status_card_enabled = true;
        state->test_mode = APP_TEST_MODE_NORMAL;
        state->info.display_state = (uint8_t)state->test_mode;
        response_status_only(request, APP_STATUS_OK, response);
        return;
    }

    case APP_CMD_BITMAP_BEGIN: {
        uint16_t width;
        uint16_t height;
        uint32_t data_len;
        uint8_t format;
        bool ok;

        if (request->payload_len != 11u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }

        width = read_u16_le(&request->payload[0]);
        height = read_u16_le(&request->payload[2]);
        data_len = read_u32_le(&request->payload[4]);
        format = request->payload[8];
        if (format != APP_BITMAP_FORMAT_INDEXED_2BPP) {
            response_status_only(request, APP_STATUS_INVALID_STATE, response);
            return;
        }

        ok = solum_display_bitmap_begin(width, height, data_len);
        if (!ok) {
            response_status_only(request, APP_STATUS_INVALID_STATE, response);
            return;
        }

        state->bitmap_enabled = false;
        state->status_card_enabled = false;
        state->test_mode = APP_TEST_MODE_NORMAL;
        response_status_only(request, APP_STATUS_OK, response);
        return;
    }

    case APP_CMD_BITMAP_CHUNK: {
        uint32_t offset;
        bool ok;

        if ((request->payload_len < 5u) || (request->payload_len > APP_PROTOCOL_MAX_PAYLOAD_LEN)) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }

        offset = read_u32_le(&request->payload[0]);
        ok = solum_display_bitmap_write(offset, &request->payload[4], (uint16_t)(request->payload_len - 4u));
        if (!ok) {
            response_status_only(request, APP_STATUS_INVALID_STATE, response);
            return;
        }

        response_status_only(request, APP_STATUS_OK, response);
        return;
    }

    case APP_CMD_BITMAP_COMMIT:
        if (request->payload_len != 0u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        if (!solum_display_bitmap_is_complete()) {
            response_status_only(request, APP_STATUS_INVALID_STATE, response);
            return;
        }
        state->bitmap_enabled = true;
        state->status_card_enabled = false;
        state->test_mode = APP_TEST_MODE_NORMAL;
        state->info.display_state = 6u;
        response_status_only(request, APP_STATUS_OK, response);
        return;

    case APP_CMD_BITMAP_CLEAR:
        if (request->payload_len != 0u) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        solum_display_bitmap_clear();
        state->bitmap_enabled = false;
        state->test_mode = APP_TEST_MODE_NORMAL;
        state->info.display_state = (uint8_t)state->test_mode;
        response_status_only(request, APP_STATUS_OK, response);
        return;

    case APP_CMD_GET_TEXT: {
        size_t text_len = app_text_len(state->text);
        response_begin(request, APP_STATUS_OK, text_len, response);
        if (text_len > 0u) {
            memcpy(&response->buffer[5], state->text, text_len);
        }
        return;
    }

    case APP_CMD_REBOOT:
        if ((request->payload_len != 1u) || (request->payload[0] != 0xA5u)) {
            response_status_only(request, APP_STATUS_INVALID_LENGTH, response);
            return;
        }
        response_status_only(request, APP_STATUS_OK, response);
        return;

    default:
        response_status_only(request, APP_STATUS_UNKNOWN_CMD, response);
        return;
    }
}
