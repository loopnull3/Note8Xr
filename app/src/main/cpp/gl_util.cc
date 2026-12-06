#include "gl_util.h"

#include <cstring>
#include <vector>

namespace n8 {
namespace {

GLuint Compile(GLenum type, const char* src, const char* name) {
  GLuint shader = glCreateShader(type);
  glShaderSource(shader, 1, &src, nullptr);
  glCompileShader(shader);
  GLint ok = GL_FALSE;
  glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
  if (!ok) {
    GLint len = 0;
    glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &len);
    std::vector<char> log(len > 1 ? len : 1, 0);
    glGetShaderInfoLog(shader, static_cast<GLsizei>(log.size()), nullptr, log.data());
    LOGE("%s %s shader compile failed: %s", name, type == GL_VERTEX_SHADER ? "vertex" : "fragment",
         log.data());
    glDeleteShader(shader);
    return 0;
  }
  return shader;
}

}  // namespace

GLuint BuildProgram(const char* vertex_src, const char* fragment_src, const char* debug_name) {
  GLuint vs = Compile(GL_VERTEX_SHADER, vertex_src, debug_name);
  GLuint fs = Compile(GL_FRAGMENT_SHADER, fragment_src, debug_name);
  if (!vs || !fs) {
    if (vs) glDeleteShader(vs);
    if (fs) glDeleteShader(fs);
    return 0;
  }
  GLuint program = glCreateProgram();
  glAttachShader(program, vs);
  glAttachShader(program, fs);
  glLinkProgram(program);
  glDeleteShader(vs);
  glDeleteShader(fs);
  GLint ok = GL_FALSE;
  glGetProgramiv(program, GL_LINK_STATUS, &ok);
  if (!ok) {
    GLint len = 0;
    glGetProgramiv(program, GL_INFO_LOG_LENGTH, &len);
    std::vector<char> log(len > 1 ? len : 1, 0);
    glGetProgramInfoLog(program, static_cast<GLsizei>(log.size()), nullptr, log.data());
    LOGE("%s program link failed: %s", debug_name, log.data());
    glDeleteProgram(program);
    return 0;
  }
  return program;
}

bool CheckGlErrors(const char* where) {
  bool clean = true;
  for (GLenum err = glGetError(); err != GL_NO_ERROR; err = glGetError()) {
    LOGE("GL error 0x%04x at %s", err, where);
    clean = false;
  }
  return clean;
}

bool HasGlExtension(const char* name) {
  GLint count = 0;
  glGetIntegerv(GL_NUM_EXTENSIONS, &count);
  for (GLint i = 0; i < count; ++i) {
    const char* ext = reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS, static_cast<GLuint>(i)));
    if (ext && std::strcmp(ext, name) == 0) return true;
  }
  return false;
}

}  // namespace n8
