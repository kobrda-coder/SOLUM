#ifndef APP_PROTOCOL_H
#define APP_PROTOCOL_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define APP_PROTOCOL_MAX_TEXT_LEN 64u
#define APP_PROTOCOL_MAX_RENDER_TITLE_LEN 24u
#define APP_PROTOCOL_MAX_RENDER_VALUE_LEN 12u
#define APP_PROTOCOL_MAX_PAYLOAD_LEN 80u
#define APP_PROTOCOL_MAX_RESPONSE_LEN 96u
#define APP_BITMAP_WIDTH 360u
#define APP_BITMAP_HEIGHT 184u
#define APP_BITMAP_BUFFER_SIZE ((APP_BITMAP_WIDTH * APP_BITMAP_HEIGHT) / 4u)
#define APP_BITMAP_FORMAT_INDEXED_2BPP 0x01u

typedef enum {
    APP_STATUS_OK = 0x00,
    APP_STATUS_UNKNOWN_CMD = 0x01,
    APP_STATUS_INVALID_LENGTH = 0x02,
    APP_STATUS_INVALID_STATE = 0x03,
    APP_STATUS_NOT_SUPPORTED_YET = 0x04,
    APP_STATUS_INTERNAL_ERROR = 0x05,
} app_status_t;

typedef enum {
    APP_CMD_PING = 0x01,
    APP_CMD_GET_INFO = 0x02,
    APP_CMD_SET_TEST_MODE = 0x03,
    APP_CMD_SET_TEXT = 0x04,
    APP_CMD_GET_TEXT = 0x05,
    APP_CMD_REBOOT = 0x06,
    APP_CMD_SET_STATUS_CARD = 0x07,
    APP_CMD_BITMAP_BEGIN = 0x08,
    APP_CMD_BITMAP_CHUNK = 0x09,
    APP_CMD_BITMAP_COMMIT = 0x0A,
    APP_CMD_BITMAP_CLEAR = 0x0B,
} app_cmd_id_t;

typedef enum {
    APP_TEST_MODE_NORMAL = 0x00,
    APP_TEST_MODE_BLACK = 0x01,
    APP_TEST_MODE_WHITE = 0x02,
    APP_TEST_MODE_RED = 0x03,
    APP_TEST_MODE_YELLOW = 0x04,
    APP_TEST_MODE_DEMO = 0x05,
} app_test_mode_t;

typedef enum {
    APP_RENDER_THEME_NORMAL = 0x00,
    APP_RENDER_THEME_WARN = 0x01,
    APP_RENDER_THEME_CRITICAL = 0x02,
} app_render_theme_t;

typedef struct {
    uint8_t protocol_version;
    uint8_t fw_version_major;
    uint8_t fw_version_minor;
    uint8_t fw_version_patch;
    uint32_t capabilities;
    uint16_t battery_mv;
    uint8_t display_state;
} app_device_info_t;

typedef struct {
    app_test_mode_t test_mode;
    char text[APP_PROTOCOL_MAX_TEXT_LEN + 1u];
    bool status_card_enabled;
    bool bitmap_enabled;
    app_render_theme_t render_theme;
    char render_title[APP_PROTOCOL_MAX_RENDER_TITLE_LEN + 1u];
    char render_value[APP_PROTOCOL_MAX_RENDER_VALUE_LEN + 1u];
    app_device_info_t info;
} app_state_t;

typedef struct {
    uint8_t cmd_id;
    uint8_t seq;
    uint16_t payload_len;
    const uint8_t *payload;
} app_request_t;

typedef struct {
    uint8_t buffer[APP_PROTOCOL_MAX_RESPONSE_LEN];
    size_t len;
} app_response_t;

void app_state_init(app_state_t *state);
bool app_parse_request(const uint8_t *data, size_t len, app_request_t *request);
void app_handle_request(app_state_t *state, const app_request_t *request, app_response_t *response);

#endif
