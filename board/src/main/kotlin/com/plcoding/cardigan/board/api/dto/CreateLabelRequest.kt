package com.plcoding.cardigan.board.api.dto

import com.plcoding.cardigan.board.domain.model.LABEL_NAME_MAX_LENGTH
import com.plcoding.cardigan.common.api.validation.Required
import com.plcoding.cardigan.common.api.validation.ValidEnum
import com.plcoding.cardigan.common.api.validation.ValidText

data class CreateLabelRequest(
    @Required
    @ValidText(min = 1, max = LABEL_NAME_MAX_LENGTH)
    val name: String?,
    @Required
    @ValidEnum(LabelColorDto::class)
    val color: String?,
)
