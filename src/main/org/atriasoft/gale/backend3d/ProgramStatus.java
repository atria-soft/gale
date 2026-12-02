package org.atriasoft.gale.backend3d;

/**
 * What the driver says of a shader program.
 * @param linked whether the link succeeded
 * @param attachedShaders number of shaders attached
 * @param infoLog the info log of the program ("" when empty)
 */
public record ProgramStatus(boolean linked, int attachedShaders, String infoLog) {
}
