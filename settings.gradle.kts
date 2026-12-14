rootProject.name = "lolance"

include("hype-news")
project(":hype-news").projectDir = file("services/hype-news")

include("services:graphql-bff")