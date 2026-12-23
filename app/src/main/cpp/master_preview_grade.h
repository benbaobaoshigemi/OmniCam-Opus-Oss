#pragma once

#include <GLES3/gl3.h>
#include <memory>
struct AppliedMasterPreview;
struct PlainPreviewGrade;

namespace master_preview {

enum class PreviewTarget { Center, Atlas };
GLuint renderPreviewGrade(GLuint source, GLsizei width, GLsizei height, PreviewTarget target, const std::shared_ptr<const PlainPreviewGrade> &grade);
void recordPreviewAtlas(GLuint texture, GLsizei width, GLsizei height, std::shared_ptr<const AppliedMasterPreview> applied);
void resetPreviewAtlas();
int gradePreviewAtlas(int texture);

}  // namespace master_preview
