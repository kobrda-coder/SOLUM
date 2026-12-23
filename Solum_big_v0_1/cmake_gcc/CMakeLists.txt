# Define minimal required version of CMake.
cmake_minimum_required(VERSION "3.25")

# Project definition
project(
	Solum_big_v0_1
	VERSION 1.0
	LANGUAGES C CXX ASM
)

# Include the definition of the slc_solum_tag_fw_v0 target,
# which contains the content of the SLC project
include(solum_tag_fw_v0.cmake)

add_executable(Solum_big_v0_1
    ../gatt_db.c
    ../app_protocol.c
    ../battery_diag.c
    ../solum_display.c
)

target_include_directories(Solum_big_v0_1 PUBLIC
    ..
)

target_compile_definitions(Solum_big_v0_1 PUBLIC
    # Add additional macros here
)

target_compile_options(Solum_big_v0_1 PUBLIC
    # Set additional compiler flags here
)

target_link_options(Solum_big_v0_1 PUBLIC
    # Set additional linker flags here
)

# Link with the content defined in the SLC project
target_link_libraries(Solum_big_v0_1 PRIVATE
    slc
)

# Include managed project content if available
include(solum_tag_fw_v0_project.cmake OPTIONAL RESULT_VARIABLE managed_project)
if(managed_project)
    message(STATUS "Using managed project content from ${managed_project}")
endif()

# Force the gcc linker command
set_target_properties(Solum_big_v0_1 PROPERTIES LINKER_LANGUAGE C)

# Create .bin, .hex and .s37 artifacts after building the project
add_custom_command(TARGET Solum_big_v0_1
    POST_BUILD
    COMMAND ${CMAKE_OBJCOPY} ${OBJCOPY_SREC_CMD} "$<TARGET_FILE:Solum_big_v0_1>" "$<TARGET_FILE_DIR:Solum_big_v0_1>/$<TARGET_FILE_BASE_NAME:Solum_big_v0_1>.s37"
    COMMAND ${CMAKE_OBJCOPY} ${OBJCOPY_IHEX_CMD} "$<TARGET_FILE:Solum_big_v0_1>" "$<TARGET_FILE_DIR:Solum_big_v0_1>/$<TARGET_FILE_BASE_NAME:Solum_big_v0_1>.hex"
    COMMAND ${CMAKE_OBJCOPY} ${OBJCOPY_BIN_CMD}  "$<TARGET_FILE:Solum_big_v0_1>" "$<TARGET_FILE_DIR:Solum_big_v0_1>/$<TARGET_FILE_BASE_NAME:Solum_big_v0_1>.bin"
)

# Run post-build pipeline to perform additional post-processing
if(post_build_command)
add_custom_command(TARGET Solum_big_v0_1
    POST_BUILD
    WORKING_DIRECTORY ${CMAKE_CURRENT_LIST_DIR}/..
    COMMAND ${post_build_command}
)
endif()
